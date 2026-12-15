package com.rtshell.aiworkbench.terminal

enum class ShellMode {
    ROOT_SU,
    STANDARD_SH
}

data class TerminalLine(
    val id: Long,
    val text: String,
    val isError: Boolean = false,
    val timestamp: Long = System.currentTimeMillis()
)

data class ScriptParamDef(
    val name: String,
    val label: String,
    val defaultValue: String
)

data class ShellScriptItem(
    val fileName: String,
    val filePath: String,
    val title: String,
    val description: String,
    val params: List<ScriptParamDef>,
    val isBuiltIn: Boolean
)

data class WorkspaceFileItem(
    val name: String,
    val path: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val permissions: String,
    val lastModified: Long
)
