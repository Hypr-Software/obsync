package com.hypr.obsync.engine

object GitHygienePlaybook {
    fun commands(isWindows: Boolean): List<GitHygieneCommand> = listOf(
        GitHygieneCommand(
            id = "start_session",
            title = "Start of Session",
            command = "git pull --rebase",
            rationale = "Places your local edits cleanly on top of the latest remote commits without merge bubbles.",
            phaseTag = "SESSION",
        ),
        GitHygieneCommand(
            id = "wip_switch",
            title = "WIP Device Switch Save",
            command = "git add . && git commit -m \"wip: switching devices\" && git push",
            rationale = "Saves unfinished work before stepping away so your next device picks up cleanly.",
            phaseTag = "END",
        ),
        GitHygieneCommand(
            id = "config_pull_rebase",
            title = "Default Pull to Rebase",
            command = "git config --global pull.rebase true",
            rationale = "Prevents messy automatic merge commits whenever switching between phone and desktop.",
            phaseTag = "CONFIG",
        ),
        GitHygieneCommand(
            id = "config_autostash",
            title = "Auto-Stash Local Edits",
            command = "git config --global rebase.autoStash true",
            rationale = "Temporarily shelves uncommitted notes during a pull and reapplies them cleanly afterward.",
            phaseTag = "CONFIG",
        ),
        GitHygieneCommand(
            id = "config_autocrlf",
            title = if (isWindows) "Line Endings (Windows)" else "Line Endings (Mac / Linux)",
            command = if (isWindows) {
                "git config --global core.autocrlf true"
            } else {
                "git config --global core.autocrlf input"
            },
            rationale = "Eliminates false conflicts caused by CRLF vs LF differences across operating systems.",
            phaseTag = if (isWindows) "WIN" else "UNIX",
        ),
    )
}
