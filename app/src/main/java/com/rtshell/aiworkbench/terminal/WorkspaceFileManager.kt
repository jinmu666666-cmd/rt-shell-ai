package com.rtshell.aiworkbench.terminal

import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions

class WorkspaceFileManager(val rootDir: File) {

    init {
        if (!rootDir.exists()) {
            rootDir.mkdirs()
        }
    }

    fun listDir(dir: File = rootDir): List<WorkspaceFileItem> {
        if (!dir.exists() || !dir.isDirectory) return emptyList()
        val children = dir.listFiles() ?: return emptyList()
        return children
            .sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase() }))
            .map { file ->
                WorkspaceFileItem(
                    name = file.name,
                    path = file.absolutePath,
                    isDirectory = file.isDirectory,
                    sizeBytes = if (file.isDirectory) 0L else file.length(),
                    permissions = readPermissions(file),
                    lastModified = file.lastModified()
                )
            }
    }

    fun readText(file: File): String {
        if (!file.exists() || file.isDirectory) return ""
        return file.readText(Charsets.UTF_8)
    }

    fun writeText(file: File, content: String) {
        file.parentFile?.let { if (!it.exists()) it.mkdirs() }
        file.writeText(content, Charsets.UTF_8)
    }

    fun createFile(parentDir: File, name: String, initialContent: String = ""): File {
        val safeName = File(name).name
        if (!parentDir.exists()) parentDir.mkdirs()
        val target = File(parentDir, safeName)
        target.writeText(initialContent, Charsets.UTF_8)
        return target
    }

    fun createFolder(parentDir: File, name: String): File {
        val safeName = File(name).name
        val target = File(parentDir, safeName)
        if (!target.exists()) {
            target.mkdirs()
        }
        return target
    }

    fun delete(target: File): Boolean {
        if (!target.exists()) return false
        return if (target.isDirectory) {
            target.deleteRecursively()
        } else {
            target.delete()
        }
    }

    fun chmod777(target: File): Boolean {
        if (!target.exists()) return false
        val r = target.setReadable(true, false)
        val w = target.setWritable(true, false)
        val x = target.setExecutable(true, false)
        val osName = System.getProperty("os.name").orEmpty().lowercase()
        if (!osName.contains("win")) {
            val escaped = target.absolutePath.replace("\"", "\\\"")
            val flag = if (target.isDirectory) "-R 777" else "777"
            try {
                val suProc = ProcessBuilder("su", "-c", "chmod $flag \"$escaped\"")
                    .redirectErrorStream(true)
                    .start()
                suProc.waitFor()
                if (suProc.exitValue() == 0) return true
            } catch (_: Throwable) {
                // Fall back to standard chmod
            }
            try {
                val args = if (target.isDirectory) {
                    listOf("chmod", "-R", "777", target.absolutePath)
                } else {
                    listOf("chmod", "777", target.absolutePath)
                }
                val proc = ProcessBuilder(args)
                    .redirectErrorStream(true)
                    .start()
                proc.waitFor()
                if (proc.exitValue() == 0) return true
            } catch (_: Throwable) {
                // Fall back to Java File permission flags
            }
        }
        return r || w || x
    }

    private fun readPermissions(file: File): String {
        val prefix = if (file.isDirectory) "d" else "-"
        try {
            val perms = Files.getPosixFilePermissions(file.toPath())
            return prefix + PosixFilePermissions.toString(perms)
        } catch (_: Throwable) {
            val r = if (file.canRead()) "r" else "-"
            val w = if (file.canWrite()) "w" else "-"
            val x = if (file.canExecute()) "x" else "-"
            return "$prefix$r$w$x------"
        }
    }
}
