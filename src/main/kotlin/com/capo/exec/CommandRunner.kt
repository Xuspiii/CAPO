package com.capo.exec

import java.util.concurrent.TimeUnit

/** Result of running an external command. */
data class CommandResult(val exitCode: Int, val stdout: String, val stderr: String) {
    val ok: Boolean get() = exitCode == 0
}

/** Seam over running an external process. [extraEnv] is merged into the child environment to pass secrets off the command line. */
interface CommandRunner {
    fun run(command: List<String>, extraEnv: Map<String, String> = emptyMap()): CommandResult
}

/** Real [CommandRunner] backed by [ProcessBuilder]. */
class ProcessCommandRunner(
    private val timeoutSeconds: Long = 120,
    private val isWindows: Boolean = System.getProperty("os.name").orEmpty().lowercase().contains("win"),
) : CommandRunner {
    override fun run(command: List<String>, extraEnv: Map<String, String>): CommandResult {
        val process = ProcessBuilder(effectiveCommand(command, isWindows)).apply {
            environment().putAll(extraEnv)
        }.start()
        // Read both streams before waiting to avoid pipe-buffer deadlock on chatty output.
        val stdout = process.inputStream.bufferedReader().readText()
        val stderr = process.errorStream.bufferedReader().readText()
        val finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
        if (!finished) {
            process.destroyForcibly()
            return CommandResult(exitCode = -1, stdout = stdout, stderr = "timed out after ${timeoutSeconds}s")
        }
        return CommandResult(process.exitValue(), stdout, stderr)
    }
}

/**
 * On Windows, npm-installed CLIs are `.cmd` shims that `ProcessBuilder` can't resolve via PATHEXT
 * (you get `CreateProcess error=2`), so route through `cmd /c`. Elsewhere, run the command as-is.
 *
 * Going through `cmd /c` means args must survive **cmd's** parsing too: `ProcessBuilder` quotes args
 * containing spaces but NOT cmd metacharacters, so an x402 query URL like `…?symbol=ETH,CAKE&convert=USD`
 * has its `&` read by cmd as a command separator — splitting the invocation and dropping every flag
 * after it. [quoteForCmd] wraps such args so cmd passes them to the child verbatim.
 */
internal fun effectiveCommand(command: List<String>, windows: Boolean): List<String> =
    if (windows) listOf("cmd", "/c") + command.map(::quoteForCmd) else command

/** cmd.exe operator characters that, unquoted, break the command line (`&` is the one that bites x402 URLs). */
private const val CMD_METACHARS = "&|<>()^"

/**
 * Quote [arg] for `cmd /c` if it contains a cmd metacharacter (or a space), so cmd treats it as one
 * literal token. Args already containing a double quote are left as-is (the adapter never generates
 * those, and naive re-wrapping would corrupt them). `node`/the `.cmd` shim strips the surrounding
 * quotes, so the child process receives the clean value — exactly as if typed at the prompt.
 */
internal fun quoteForCmd(arg: String): String =
    if (arg.isNotEmpty() && '"' !in arg && arg.any { it in CMD_METACHARS || it == ' ' }) "\"$arg\"" else arg
