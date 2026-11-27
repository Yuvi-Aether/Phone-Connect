package application.phoneconnect.files

import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.platform.win32.COM.COMUtils
import com.sun.jna.platform.win32.COM.Unknown
import com.sun.jna.platform.win32.Guid
import com.sun.jna.platform.win32.Ole32
import com.sun.jna.platform.win32.WTypes
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.platform.win32.WinNT.HRESULT
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import kotlin.concurrent.thread
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext

internal suspend fun chooseFileToSend(owner: Frame, title: String): File? {
    if (!System.getProperty("os.name").startsWith("Windows")) {
        return withContext(Dispatchers.Swing) {
            val picker = FileDialog(owner, title, FileDialog.LOAD)
            try {
                picker.isVisible = true
                picker.file?.let { File(picker.directory, it) }
            } finally {
                picker.dispose()
            }
        }
    }

    val ownerHandle = HWND(Native.getWindowPointer(owner))
    val result = CompletableDeferred<File?>()
    // COM dialogs need their own STA thread so the Compose event thread can keep painting.
    thread(name = "Phone Connect file picker", isDaemon = true) {
        try {
            result.complete(showWindowsFilePicker(ownerHandle, title))
        } catch (error: Throwable) {
            result.completeExceptionally(error)
        }
    }
    return result.await()
}

private fun showWindowsFilePicker(owner: HWND, title: String): File? {
    COMUtils.checkRC(Ole32.INSTANCE.CoInitializeEx(null, Ole32.COINIT_APARTMENTTHREADED))
    try {
        val pointer = PointerByReference()
        COMUtils.checkRC(
            Ole32.INSTANCE.CoCreateInstance(
                Guid.CLSID("{DC1C5A9C-E88A-4DDE-A5A1-60F82A20AEF7}"),
                null,
                WTypes.CLSCTX_INPROC_SERVER,
                Guid.IID("{D57C7288-D4AD-4768-BE02-9D969532D960}"),
                pointer,
            )
        )
        val dialog = WindowsOpenDialog(checkNotNull(pointer.value))
        try {
            dialog.configure(title)
            val response = dialog.show(owner)
            if (response.toInt() == 0x800704C7.toInt()) return null // ERROR_CANCELLED
            COMUtils.checkRC(response)
            return dialog.selectedFile()
        } finally {
            dialog.Release()
        }
    } finally {
        Ole32.INSTANCE.CoUninitialize()
    }
}

/** IFileOpenDialog inherits the IFileDialog and IModalWindow vtables. */
private class WindowsOpenDialog(pointer: Pointer) : Unknown(pointer) {
    fun configure(title: String) {
        val options = IntByReference()
        COMUtils.checkRC(invoke(10, options)) // IFileDialog.GetOptions
        // FOS_FORCEFILESYSTEM, FOS_PATHMUSTEXIST, FOS_FILEMUSTEXIST, FOS_NOCHANGEDIR
        COMUtils.checkRC(invoke(9, options.value or 0x40 or 0x800 or 0x1000 or 0x8))
        COMUtils.checkRC(invoke(17, WString(title))) // IFileDialog.SetTitle
        COMUtils.checkRC(invoke(18, WString("Send file"))) // IFileDialog.SetOkButtonLabel
    }

    fun show(owner: HWND): HRESULT = invoke(3, owner) // IModalWindow.Show

    fun selectedFile(): File {
        val result = PointerByReference()
        COMUtils.checkRC(invoke(20, result)) // IFileDialog.GetResult
        val item = WindowsShellItem(checkNotNull(result.value))
        return try {
            File(item.fileSystemPath())
        } finally {
            item.Release()
        }
    }

    private fun invoke(method: Int, vararg arguments: Any?): HRESULT =
        _invokeNativeObject(method, arrayOf(pointer, *arguments), HRESULT::class.java) as HRESULT
}

private class WindowsShellItem(pointer: Pointer) : Unknown(pointer) {
    fun fileSystemPath(): String {
        val path = PointerByReference()
        COMUtils.checkRC(
            _invokeNativeObject(
                5, arrayOf(pointer, 0x80058000.toInt(), path), HRESULT::class.java,
            ) as HRESULT
        ) // IShellItem.GetDisplayName, SIGDN_FILESYSPATH
        val value = checkNotNull(path.value)
        return try {
            value.getWideString(0)
        } finally {
            Ole32.INSTANCE.CoTaskMemFree(value)
        }
    }
}
