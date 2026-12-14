package io.github.xiankai.ciconnectiondoctor.asha

object CochlearHold {

    const val PACKAGE = "com.cochlear.clientremote"
    const val BACKGROUND_OP = "RUN_ANY_IN_BACKGROUND"
    const val RESTRICTED_MODE = "ignore"
    const val UNSET_MODE = "default"

    private val appClient = Regex("""^\s*app_if:\s*\d+,\s*appName:\s*([^,]+),""")
    private val connection = Regex("""^\s*Connection\(connId=\d+,\s*([0-9A-Fa-fXx:]+),""")

    fun backgroundMode(appOpsOutput: String): String = appOpsOutput.lineSequence()
        .map { it.trim() }
        .firstOrNull { it.startsWith("$BACKGROUND_OP:") }
        ?.removePrefix("$BACKGROUND_OP:")
        ?.substringBefore(';')
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?: UNSET_MODE

    fun holdsLink(bluetoothDump: String, address: String, packageName: String = PACKAGE): Boolean {
        val suffix = address.takeLast(5).uppercase()
        var owner: String? = null
        for (line in gattClientLines(bluetoothDump)) {
            appClient.find(line)?.let { owner = it.groupValues[1].trim() }
            val connected = connection.find(line)?.groupValues?.get(1)?.uppercase() ?: continue
            if (owner == packageName && connected.endsWith(suffix)) return true
        }
        return false
    }

    private fun gattClientLines(dump: String): List<String> {
        val lines = dump.lines()
        val gatt = lines.indexOfFirst { it.trim() == "Profile: GattService" }
        if (gatt < 0) return emptyList()
        val registered = (gatt + 1 until lines.size).firstOrNull { lines[it].trim() == "Registered App:" } ?: return emptyList()
        val depth = indent(lines[registered])
        var servers = false
        return lines.drop(registered + 1)
            .takeWhile { it.isBlank() || indent(it) > depth }
            .filter { line ->
                when (line.trim()) {
                    "Server:" -> servers = true
                    "Client:" -> servers = false
                }
                !servers
            }
    }

    private fun indent(line: String): Int = line.length - line.trimStart().length
}
