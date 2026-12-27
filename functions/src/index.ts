/**
 * Obsync Backend Proxy (Cloud Functions v2)
 *
 * Keeps all private credentials server-side so neither the GitHub OAuth
 * client secret, the GitHub App private key, nor the Better Stack ingest token
 * ever ships in the APK:
 *
 *   POST /exchange     { code, redirectUri }            -> { access_token, refresh_token, expires_in, scope }
 *   POST /refresh      { refreshToken }                 -> { access_token, refresh_token, expires_in, scope }
 *   POST /feedbacks    { title, description, diagnostics? } -> { ok: true }
 *   POST /bugs-report  { title, description, diagnostics? } -> { ok: true }
 *   POST /telemetry    [ { dt, level, message, ... } ]  -> { ok: true }
 *
 * Deploy (one time):
 *   firebase functions:secrets:set GITHUB_OAUTH_CLIENT_ID
 *   firebase functions:secrets:set GITHUB_OAUTH_CLIENT_SECRET
 *   firebase functions:secrets:set GITHUB_APP_ID
 *   firebase functions:secrets:set GITHUB_APP_PRIVATE_KEY
 *   firebase functions:secrets:set GITHUB_APP_INSTALLATION_ID
 *   firebase functions:secrets:set GITHUB_ISSUES_REPO
 *   firebase functions:secrets:set BETTER_STACK_HOST
 *   firebase functions:secrets:set BETTER_STACK_TOKEN
 *   firebase functions:secrets:set ENFORCE_PLAY_INTEGRITY  # "true" once Play-signed build is live
 *   npm --prefix functions install
 *   firebase deploy --only functions
 */
import { createSign } from "node:crypto";
import { defineSecret, defineString } from "firebase-functions/params";
import { onRequest } from "firebase-functions/v2/https";

const GITHUB_TOKEN_URL = "https://github.com/login/oauth/access_token";
const GITHUB_API_BASE = "https://api.github.com";
const PLAY_INTEGRITY_PACKAGE = "com.hypr.obsync";
const METADATA_TOKEN_URL =
  "http://metadata.google.internal/computeMetadata/v1/instance/service-accounts/default/token";

// Host of the Firebase Hosting page that catches the GitHub App install redirect.
// Defaults to the production project so existing deploys keep working; staging
// overrides it via functions/.env.<project> (or the WEB_REDIRECT_HOST env var).
const webRedirectHost = defineString("WEB_REDIRECT_HOST", {
  default: "gen-lang-client-0817493717.firebaseapp.com",
});

const clientId = defineSecret("GITHUB_OAUTH_CLIENT_ID");
const clientSecret = defineSecret("GITHUB_OAUTH_CLIENT_SECRET");
const appId = defineSecret("GITHUB_APP_ID");
const appPrivateKey = defineSecret("GITHUB_APP_PRIVATE_KEY");
const appInstallationId = defineSecret("GITHUB_APP_INSTALLATION_ID");
const issuesRepo = defineSecret("GITHUB_ISSUES_REPO");
const betterStackHost = defineSecret("BETTER_STACK_HOST");
const betterStackToken = defineSecret("BETTER_STACK_TOKEN");
const enforcePlayIntegrity = defineSecret("ENFORCE_PLAY_INTEGRITY");

const TITLE_MIN = 5;
const TITLE_MAX = 120;
const DESC_MIN = 10;
const DESC_MAX = 4000;
const TELEMETRY_MAX_EVENTS = 100;
const TELEMETRY_MAX_BYTES = 128 * 1024;
const RATE_WINDOW_MS = 10 * 60 * 1000;
const RATE_MAX_FEEDBACK = 5;
const RATE_MAX_OAUTH = 20;
const RATE_MAX_TELEMETRY = 30;
const RATE_BUCKET_CAP = 5_000;
const UPSTREAM_TIMEOUT_MS = 10_000;
const REPO_SLUG_REGEX = /^[A-Za-z0-9_.-]+\/[A-Za-z0-9_.-]+$/;
const NUMERIC_ID_REGEX = /^\d+$/;
const TOKEN_REFRESH_BUFFER_MS = 5 * 60 * 1000;
const SAFE_HOSTNAME_REGEX = /^[A-Za-z0-9.-]+$/;

const rateBuckets = new Map<string, number[]>();
let cachedInstallationToken: { token: string; expiresAtMs: number; repo: string } | null = null;
let cachedGcpToken: { token: string; expiresAtMs: number } | null = null;

interface TokenResponse {
  access_token?: string;
  refresh_token?: string;
  expires_in?: number;
  scope?: string;
  error?: string;
  error_description?: string;
}

interface PlayIntegrityDecodeResponse {
  tokenPayloadExternal?: {
    appIntegrity?: {
      appRecognitionVerdict?: string;
      packageName?: string;
    };
    deviceIntegrity?: {
      deviceRecognitionVerdict?: string[];
    };
  };
}

function allowedRedirectUris(): Set<string> {
  const host = webRedirectHost
    .value()
    .trim()
    .replace(/^https?:\/\//i, "")
    .replace(/\/+$/, "");
  const uris = new Set(["obsync://auth/callback"]);
  if (host) uris.add(`https://${host}/github-installed`);
  return uris;
}

function githubTokenParams(extra: Record<string, string>): URLSearchParams {
  return new URLSearchParams({
    client_id: clientId.value(),
    client_secret: clientSecret.value(),
    ...extra,
  });
}

async function callGitHub(extra: Record<string, string>): Promise<TokenResponse> {
  const response = await fetch(GITHUB_TOKEN_URL, {
    method: "POST",
    headers: {
      Accept: "application/json",
      "Content-Type": "application/x-www-form-urlencoded",
    },
    body: githubTokenParams(extra),
    signal: AbortSignal.timeout(UPSTREAM_TIMEOUT_MS),
  });
  return (await response.json()) as TokenResponse;
}

function forwardToken(data: TokenResponse): {
  access_token: string;
  refresh_token: string;
  expires_in: number;
  scope: string;
} {
  return {
    access_token: data.access_token ?? "",
    refresh_token: data.refresh_token ?? "",
    expires_in: data.expires_in ?? 0,
    scope: data.scope ?? "",
  };
}

function getClientIp(req: { ip?: string; headers: Record<string, string | string[] | undefined> }): string {
  const forwarded = req.headers["x-forwarded-for"];
  const raw = Array.isArray(forwarded) ? forwarded[0] : forwarded;
  return raw?.split(",")[0]?.trim() || req.ip || "unknown";
}

function isRateLimited(bucketKey: string, maxRequests: number): boolean {
  const now = Date.now();
  // Prune stale buckets if map grows large under distributed traffic.
  if (rateBuckets.size > RATE_BUCKET_CAP) {
    for (const [key, timestamps] of rateBuckets.entries()) {
      const fresh = timestamps.filter((ts) => now - ts < RATE_WINDOW_MS);
      if (fresh.length === 0) rateBuckets.delete(key);
      else rateBuckets.set(key, fresh);
    }
  }
  const recent = (rateBuckets.get(bucketKey) ?? []).filter((ts) => now - ts < RATE_WINDOW_MS);
  if (recent.length >= maxRequests) {
    rateBuckets.set(bucketKey, recent);
    return true;
  }
  recent.push(now);
  rateBuckets.set(bucketKey, recent);
  return false;
}

function shouldEnforceIntegrity(): boolean {
  try {
    return enforcePlayIntegrity.value().trim().toLowerCase() === "true";
  } catch {
    return false;
  }
}

async function getGcpAccessToken(): Promise<string | null> {
  if (cachedGcpToken && Date.now() < cachedGcpToken.expiresAtMs - 60_000) {
    return cachedGcpToken.token;
  }
  try {
    const response = await fetch(METADATA_TOKEN_URL, {
      headers: { "Metadata-Flavor": "Google" },
      signal: AbortSignal.timeout(5_000),
    });
    if (!response.ok) return null;
    const data = (await response.json()) as { access_token?: string; expires_in?: number };
    if (!data.access_token) return null;
    cachedGcpToken = {
      token: data.access_token,
      expiresAtMs: Date.now() + Math.max(data.expires_in ?? 300, 60) * 1000,
    };
    return data.access_token;
  } catch {
    return null;
  }
}

async function verifyPlayIntegrityToken(rawToken: string | undefined): Promise<{ ok: boolean; reason?: string }> {
  const enforcing = shouldEnforceIntegrity();
  const token = rawToken?.trim() ?? "";
  if (!token) {
    return enforcing ? { ok: false, reason: "missing_integrity_token" } : { ok: true };
  }
  const gcpToken = await getGcpAccessToken();
  if (!gcpToken) {
    return enforcing ? { ok: false, reason: "integrity_auth_unavailable" } : { ok: true };
  }
  try {
    const response = await fetch(
      `https://playintegrity.googleapis.com/v1/${PLAY_INTEGRITY_PACKAGE}:decodeIntegrityToken`,
      {
        method: "POST",
        headers: {
          Authorization: `Bearer ${gcpToken}`,
          "Content-Type": "application/json",
        },
        body: JSON.stringify({ integrity_token: token }),
        signal: AbortSignal.timeout(UPSTREAM_TIMEOUT_MS),
      },
    );
    if (!response.ok) {
      return enforcing ? { ok: false, reason: "integrity_decode_failed" } : { ok: true };
    }
    const decoded = (await response.json()) as PlayIntegrityDecodeResponse;
    const payload = decoded.tokenPayloadExternal;
    const appOk =
      payload?.appIntegrity?.packageName === PLAY_INTEGRITY_PACKAGE &&
      payload?.appIntegrity?.appRecognitionVerdict === "PLAY_RECOGNIZED";
    const deviceVerdicts = payload?.deviceIntegrity?.deviceRecognitionVerdict ?? [];
    const deviceOk =
      deviceVerdicts.includes("MEETS_DEVICE_INTEGRITY") ||
      deviceVerdicts.includes("MEETS_STRONG_INTEGRITY");
    if (!appOk || !deviceOk) {
      return enforcing ? { ok: false, reason: "integrity_verdict_rejected" } : { ok: true };
    }
    return { ok: true };
  } catch {
    return enforcing ? { ok: false, reason: "integrity_check_error" } : { ok: true };
  }
}

interface FeedbackDiagnostics {
  appVersion?: unknown;
  versionCode?: unknown;
  androidVersion?: unknown;
  apiLevel?: unknown;
  deviceManufacturer?: unknown;
  deviceModel?: unknown;
}

function cleanText(value: unknown, maxLength: number): string {
  if (typeof value !== "string") return "";
  return value.replace(/\u0000/g, "").trim().slice(0, maxLength);
}

function escapeFence(value: string): string {
  return value.replace(/```/g, "'''");
}

function formatIssueBody(description: string, diagnostics: FeedbackDiagnostics | undefined): string {
  const safeDesc = escapeFence(description);
  const parts = [safeDesc];
  if (diagnostics && typeof diagnostics === "object") {
    const appVersion = cleanText(diagnostics.appVersion, 40);
    const versionCode =
      typeof diagnostics.versionCode === "number" && Number.isFinite(diagnostics.versionCode)
        ? Math.trunc(diagnostics.versionCode)
        : null;
    const androidVersion = cleanText(diagnostics.androidVersion, 32);
    const apiLevel =
      typeof diagnostics.apiLevel === "number" && Number.isFinite(diagnostics.apiLevel)
        ? Math.trunc(diagnostics.apiLevel)
        : null;
    const manufacturer = cleanText(diagnostics.deviceManufacturer, 60);
    const model = cleanText(diagnostics.deviceModel, 80);

    const lines: string[] = [];
    if (appVersion) lines.push(`- **App version:** ${appVersion}${versionCode !== null ? ` (${versionCode})` : ""}`);
    if (androidVersion) lines.push(`- **Android:** ${androidVersion}${apiLevel !== null ? ` (API ${apiLevel})` : ""}`);
    if (manufacturer || model) lines.push(`- **Device:** ${[manufacturer, model].filter(Boolean).join(" ")}`);
    if (lines.length > 0) {
      parts.push("", "### Device details", ...lines);
    }
  }
  return parts.join("\n");
}

function createAppJwt(resolvedAppId: string, rawPrivateKey: string): string {
  const nowSec = Math.floor(Date.now() / 1000);
  const header = Buffer.from(JSON.stringify({ alg: "RS256", typ: "JWT" })).toString("base64url");
  const payload = Buffer.from(
    JSON.stringify({
      iat: nowSec - 60,
      exp: nowSec + 540,
      iss: resolvedAppId,
    }),
  ).toString("base64url");
  const signingInput = `${header}.${payload}`;
  const normalizedKey = rawPrivateKey.replace(/\\n/g, "\n").trim();
  const signer = createSign("RSA-SHA256");
  signer.update(signingInput);
  signer.end();
  const signature = signer.sign(normalizedKey).toString("base64url");
  return `${signingInput}.${signature}`;
}

async function getInstallationToken(repoSlug: string): Promise<string | null> {
  if (
    cachedInstallationToken &&
    cachedInstallationToken.repo === repoSlug &&
    Date.now() < cachedInstallationToken.expiresAtMs - TOKEN_REFRESH_BUFFER_MS
  ) {
    return cachedInstallationToken.token;
  }

  const resolvedAppId = appId.value().trim();
  const installId = appInstallationId.value().trim();
  const privateKey = appPrivateKey.value().trim();
  if (!NUMERIC_ID_REGEX.test(resolvedAppId) || !NUMERIC_ID_REGEX.test(installId) || !privateKey) {
    return null;
  }

  const repoName = repoSlug.split("/")[1];
  let jwt: string;
  try {
    jwt = createAppJwt(resolvedAppId, privateKey);
  } catch {
    return null;
  }

  const response = await fetch(`${GITHUB_API_BASE}/app/installations/${installId}/access_tokens`, {
    method: "POST",
    headers: {
      Accept: "application/vnd.github+json",
      Authorization: `Bearer ${jwt}`,
      "Content-Type": "application/json",
      "X-GitHub-Api-Version": "2022-11-28",
      "User-Agent": "obsync-feedback-proxy",
    },
    body: JSON.stringify({
      repositories: [repoName],
      permissions: { issues: "write" },
    }),
    signal: AbortSignal.timeout(UPSTREAM_TIMEOUT_MS),
  });
  if (!response.ok) return null;

  const data = (await response.json()) as { token?: string; expires_at?: string };
  if (!data.token) return null;
  const parsedExpiry = data.expires_at ? Date.parse(data.expires_at) : NaN;
  const expiresAtMs = Number.isFinite(parsedExpiry) ? parsedExpiry : Date.now() + 55 * 60 * 1000;
  cachedInstallationToken = { token: data.token, expiresAtMs, repo: repoSlug };
  return data.token;
}

async function createGitHubIssue(
  label: "enhancement" | "bug",
  title: string,
  body: string,
): Promise<boolean> {
  const repo = issuesRepo.value().trim();
  if (!REPO_SLUG_REGEX.test(repo)) return false;
  const token = await getInstallationToken(repo);
  if (!token) return false;
  const response = await fetch(`${GITHUB_API_BASE}/repos/${repo}/issues`, {
    method: "POST",
    headers: {
      Accept: "application/vnd.github+json",
      Authorization: `Bearer ${token}`,
      "Content-Type": "application/json",
      "X-GitHub-Api-Version": "2022-11-28",
      "User-Agent": "obsync-feedback-proxy",
    },
    body: JSON.stringify({ title, body, labels: [label] }),
    signal: AbortSignal.timeout(UPSTREAM_TIMEOUT_MS),
  });
  if (response.status === 401) {
    cachedInstallationToken = null;
  }
  return response.ok;
}

function normalizeBetterStackHost(raw: string): string | null {
  const host = raw.trim().replace(/^https?:\/\//i, "").replace(/\/+$/, "");
  if (!host || !SAFE_HOSTNAME_REGEX.test(host) || host === "localhost" || host.endsWith(".local")) {
    return null;
  }
  return host;
}

function sanitizeTelemetryEvent(raw: unknown): Record<string, unknown> | null {
  if (!raw || typeof raw !== "object" || Array.isArray(raw)) return null;
  const src = raw as Record<string, unknown>;
  const message = cleanText(src.message, 2_000);
  if (!message) return null;
  const out: Record<string, unknown> = {
    dt: cleanText(src.dt, 40) || new Date().toISOString(),
    level: cleanText(src.level, 16) || "info",
    message,
    event_type: cleanText(src.event_type, 64) || "app_event",
    service: "obsync-android",
    install_id: cleanText(src.install_id, 64),
    app_version: cleanText(src.app_version, 48),
    build_type: cleanText(src.build_type, 16),
    os_version: cleanText(src.os_version, 64),
    device_model: cleanText(src.device_model, 96),
  };
  if (src.code_location) out.code_location = cleanText(src.code_location, 256);
  if (src.stack_trace) out.stack_trace = cleanText(src.stack_trace, 8_000);
  if (src.context && typeof src.context === "object" && !Array.isArray(src.context)) {
    const safeCtx: Record<string, string | number | boolean> = {};
    for (const [k, v] of Object.entries(src.context as Record<string, unknown>).slice(0, 20)) {
      const cleanKey = cleanText(k, 48);
      if (!cleanKey) continue;
      if (typeof v === "string") safeCtx[cleanKey] = cleanText(v, 256);
      else if (typeof v === "number" && Number.isFinite(v)) safeCtx[cleanKey] = v;
      else if (typeof v === "boolean") safeCtx[cleanKey] = v;
    }
    if (Object.keys(safeCtx).length > 0) out.context = safeCtx;
  }
  return out;
}

export const oauth = onRequest(
  {
    secrets: [
      clientId,
      clientSecret,
      appId,
      appPrivateKey,
      appInstallationId,
      issuesRepo,
      betterStackHost,
      betterStackToken,
      enforcePlayIntegrity,
    ],
    cors: false,
  },
  async (req, res) => {
    const segment = req.path.split("/").filter(Boolean).pop();
    const clientIp = getClientIp(req);
    const rawIntegrityToken = req.headers["x-play-integrity-token"];
    const integrityToken = Array.isArray(rawIntegrityToken) ? rawIntegrityToken[0] : rawIntegrityToken;

    if (req.method === "POST" && segment === "exchange") {
      if (isRateLimited(`oauth:${clientIp}`, RATE_MAX_OAUTH)) {
        res.status(429).json({ error: "rate_limited" });
        return;
      }
      const integrity = await verifyPlayIntegrityToken(integrityToken);
      if (!integrity.ok) {
        res.status(403).json({ error: integrity.reason ?? "integrity_failed" });
        return;
      }
      const { code, redirectUri } = (req.body ?? {}) as {
        code?: string;
        redirectUri?: string;
      };
      if (!code || !redirectUri) {
        res.status(400).json({ error: "missing_params" });
        return;
      }
      if (!allowedRedirectUris().has(redirectUri)) {
        res.status(400).json({ error: "invalid_redirect_uri" });
        return;
      }
      const data = await callGitHub({
        code,
        redirect_uri: redirectUri,
      });
      if (data.error || !data.access_token) {
        res.status(401).json({
          error: data.error ?? "exchange_failed",
          error_description: data.error_description,
        });
        return;
      }
      res.json(forwardToken(data));
      return;
    }

    if (req.method === "POST" && segment === "refresh") {
      if (isRateLimited(`oauth:${clientIp}`, RATE_MAX_OAUTH)) {
        res.status(429).json({ error: "rate_limited" });
        return;
      }
      const integrity = await verifyPlayIntegrityToken(integrityToken);
      if (!integrity.ok) {
        res.status(403).json({ error: integrity.reason ?? "integrity_failed" });
        return;
      }
      const { refreshToken } = (req.body ?? {}) as { refreshToken?: string };
      if (!refreshToken) {
        res.status(400).json({ error: "missing_params" });
        return;
      }
      const data = await callGitHub({
        grant_type: "refresh_token",
        refresh_token: refreshToken,
      });
      if (data.error || !data.access_token) {
        res.status(401).json({
          error: data.error ?? "refresh_failed",
          error_description: data.error_description,
        });
        return;
      }
      res.json(forwardToken(data));
      return;
    }

    if (req.method === "POST" && (segment === "feedbacks" || segment === "bugs-report")) {
      if (isRateLimited(`feedback:${clientIp}`, RATE_MAX_FEEDBACK)) {
        res.status(429).json({ ok: false, error: "rate_limited" });
        return;
      }
      const integrity = await verifyPlayIntegrityToken(integrityToken);
      if (!integrity.ok) {
        res.status(403).json({ ok: false, error: integrity.reason ?? "integrity_failed" });
        return;
      }
      const body = (req.body ?? {}) as {
        title?: unknown;
        description?: unknown;
        diagnostics?: FeedbackDiagnostics;
      };
      const title = cleanText(body.title, TITLE_MAX + 1);
      const description = cleanText(body.description, DESC_MAX + 1);
      if (
        title.length < TITLE_MIN ||
        title.length > TITLE_MAX ||
        description.length < DESC_MIN ||
        description.length > DESC_MAX
      ) {
        res.status(400).json({ ok: false, error: "invalid_payload" });
        return;
      }
      const label = segment === "bugs-report" ? "bug" : "enhancement";
      const issueBody = formatIssueBody(description, body.diagnostics);
      const created = await createGitHubIssue(label, title, issueBody);
      if (!created) {
        res.status(502).json({ ok: false, error: "upstream_failed" });
        return;
      }
      res.status(201).json({ ok: true });
      return;
    }

    if (req.method === "POST" && segment === "telemetry") {
      if (isRateLimited(`telemetry:${clientIp}`, RATE_MAX_TELEMETRY)) {
        res.status(429).json({ ok: false, error: "rate_limited" });
        return;
      }
      const integrity = await verifyPlayIntegrityToken(integrityToken);
      if (!integrity.ok) {
        res.status(403).json({ ok: false, error: integrity.reason ?? "integrity_failed" });
        return;
      }
      if (!Array.isArray(req.body) || req.body.length === 0 || req.body.length > TELEMETRY_MAX_EVENTS) {
        res.status(400).json({ ok: false, error: "invalid_batch" });
        return;
      }
      const sanitized = req.body.map(sanitizeTelemetryEvent).filter((e): e is Record<string, unknown> => e !== null);
      if (sanitized.length === 0) {
        res.status(400).json({ ok: false, error: "empty_batch" });
        return;
      }
      const serialized = JSON.stringify(sanitized);
      if (Buffer.byteLength(serialized, "utf8") > TELEMETRY_MAX_BYTES) {
        res.status(413).json({ ok: false, error: "payload_too_large" });
        return;
      }
      const host = normalizeBetterStackHost(betterStackHost.value());
      const token = betterStackToken.value().trim();
      if (!host || !token) {
        res.status(503).json({ ok: false, error: "telemetry_unconfigured" });
        return;
      }
      try {
        const upstream = await fetch(`https://${host}/`, {
          method: "POST",
          headers: {
            Authorization: `Bearer ${token}`,
            "Content-Type": "application/json",
          },
          body: serialized,
          signal: AbortSignal.timeout(UPSTREAM_TIMEOUT_MS),
        });
        if (!upstream.ok) {
          res.status(upstream.status >= 500 || upstream.status === 429 ? 502 : 400).json({
            ok: false,
            error: "upstream_rejected",
          });
          return;
        }
        res.status(202).json({ ok: true });
      } catch {
        res.status(502).json({ ok: false, error: "upstream_unreachable" });
      }
      return;
    }

    res.status(404).json({ error: "not_found" });
  },
);
