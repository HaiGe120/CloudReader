package io.github.haige120.cloudreader.desktop

import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.win32.StdCallLibrary
import io.github.haige120.cloudreader.core.reader.BookEdition
import java.io.File
import java.io.IOException

internal fun desktopBookEdition(file: File): BookEdition {
    val attributes = BookEdition.read(file)
    if (!System.getProperty("os.name").startsWith("Windows", ignoreCase = true)) return attributes
    return attributes.copy(key = WindowsIdentity.read(file))
}

/**
 * Windows can give two different files identical size, creation and write times. Use the
 * volume + file ID for replacements and the metadata change time for in-place edits.
 * Only query attributes. Never hold a handle across a move or change the imported file.
 */
private object WindowsIdentity {
    private const val FILE_READ_ATTRIBUTES = 0x80
    private const val SHARE_READ_WRITE_DELETE = 7
    private const val OPEN_EXISTING = 3
    private const val FILE_BASIC_INFO = 0
    private const val FILE_ID_INFO = 18

    private interface Kernel : StdCallLibrary {
        fun CreateFileW(name: WString, access: Int, share: Int, security: Pointer?, mode: Int, flags: Int, template: Pointer?): Pointer
        fun GetFileInformationByHandleEx(file: Pointer, kind: Int, buffer: Pointer, size: Int): Boolean
        fun GetFileInformationByHandle(file: Pointer, buffer: Pointer): Boolean
        fun CloseHandle(file: Pointer): Boolean
    }

    private val kernel = Native.load("kernel32", Kernel::class.java)

    fun read(file: File): String {
        val handle = kernel.CreateFileW(WString(file.absolutePath), FILE_READ_ATTRIBUTES, SHARE_READ_WRITE_DELETE,
            null, OPEN_EXISTING, 0, null)
        if (Pointer.nativeValue(handle) == -1L) throw IOException("Cannot identify the book (${Native.getLastError()}).")
        try {
            return Memory(52).use { buffer ->
                // FILE_ID_INFO has a 64-bit volume number and a 128-bit ID. Older volumes can
                // expose only BY_HANDLE_FILE_INFORMATION (32-bit volume, high/low file index).
                val id = when {
                    kernel.GetFileInformationByHandleEx(handle, FILE_ID_INFO, buffer, 24) ->
                        "${buffer.getLong(0)}:${buffer.getLong(8)}:${buffer.getLong(16)}"
                    kernel.GetFileInformationByHandle(handle, buffer) ->
                        "legacy:${buffer.getInt(28)}:${buffer.getInt(44)}:${buffer.getInt(48)}"
                    else -> throw IOException("Cannot identify the book (${Native.getLastError()}).")
                }
                // ChangeTime is the fourth LARGE_INTEGER of FILE_BASIC_INFO.
                if (kernel.GetFileInformationByHandleEx(handle, FILE_BASIC_INFO, buffer, 40))
                    "$id:${buffer.getLong(24)}" else id
            }
        } finally {
            kernel.CloseHandle(handle)
        }
    }
}
