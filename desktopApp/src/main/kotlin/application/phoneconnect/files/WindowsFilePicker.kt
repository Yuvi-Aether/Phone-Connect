package application.phoneconnect.files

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
import java.io.File

private const val CANCELLED_RESULT = 0x800704C7.toInt()
private const val GET_OPTIONS = 10
private const val SET_OPTIONS = 9
private const val FORCE_FILE_SYSTEM = 0x40
private const val ALLOW_MULTISELECT = 0x200
private const val PATH_MUST_EXIST = 0x800
private const val FILE_MUST_EXIST = 0x1000
private const val NO_CHANGE_DIRECTORY = 0x8
private const val SET_TITLE = 17
private const val SET_OK_BUTTON_LABEL = 18
private const val SHOW = 3
private const val GET_RESULTS = 27
private const val GET_COUNT = 7
private const val GET_ITEM_AT = 8
private const val GET_DISPLAY_NAME = 5
private const val FILE_SYSTEM_PATH = 0x80058000.toInt()

internal fun showWindowsFilePicker(
    owner: HWND,
    title: String,
): List<File> {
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
            ),
        )
        val dialog = WindowsOpenDialog(checkNotNull(pointer.value))
        try {
            dialog.configure(title)
            val response = dialog.show(owner)
            if (response.toInt() == CANCELLED_RESULT) return emptyList()
            COMUtils.checkRC(response)
            return dialog.selectedFiles()
        } finally {
            dialog.Release()
        }
    } finally {
        Ole32.INSTANCE.CoUninitialize()
    }
}

/** IFileOpenDialog inherits the IFileDialog and IModalWindow vtables. */
private class WindowsOpenDialog(
    pointer: Pointer,
) : Unknown(pointer) {
    fun configure(title: String) {
        val options = IntByReference()
        COMUtils.checkRC(invoke(GET_OPTIONS, options))
        COMUtils.checkRC(
            invoke(
                SET_OPTIONS,
                options.value or FORCE_FILE_SYSTEM or ALLOW_MULTISELECT or PATH_MUST_EXIST or FILE_MUST_EXIST or
                    NO_CHANGE_DIRECTORY,
            ),
        )
        COMUtils.checkRC(invoke(SET_TITLE, WString(title)))
        COMUtils.checkRC(invoke(SET_OK_BUTTON_LABEL, WString("Send files")))
    }

    fun show(owner: HWND): HRESULT = invoke(SHOW, owner)

    fun selectedFiles(): List<File> {
        val result = PointerByReference()
        COMUtils.checkRC(invoke(GET_RESULTS, result))
        val items = WindowsShellItems(checkNotNull(result.value))
        return try {
            items.files()
        } finally {
            items.Release()
        }
    }

    private fun invoke(
        method: Int,
        vararg arguments: Any?,
    ): HRESULT = _invokeNativeObject(method, arrayOf(pointer, *arguments), HRESULT::class.java) as HRESULT
}

private class WindowsShellItems(
    pointer: Pointer,
) : Unknown(pointer) {
    fun files(): List<File> {
        val count = IntByReference()
        COMUtils.checkRC(invoke(GET_COUNT, count))
        return List(count.value) { index ->
            val result = PointerByReference()
            COMUtils.checkRC(invoke(GET_ITEM_AT, index, result))
            val item = WindowsShellItem(checkNotNull(result.value))
            try {
                File(item.fileSystemPath())
            } finally {
                item.Release()
            }
        }
    }

    private fun invoke(
        method: Int,
        vararg arguments: Any?,
    ): HRESULT = _invokeNativeObject(method, arrayOf(pointer, *arguments), HRESULT::class.java) as HRESULT
}

private class WindowsShellItem(
    pointer: Pointer,
) : Unknown(pointer) {
    fun fileSystemPath(): String {
        val path = PointerByReference()
        COMUtils.checkRC(
            _invokeNativeObject(
                GET_DISPLAY_NAME,
                arrayOf(pointer, FILE_SYSTEM_PATH, path),
                HRESULT::class.java,
            ) as HRESULT,
        )
        val value = checkNotNull(path.value)
        return try {
            value.getWideString(0)
        } finally {
            Ole32.INSTANCE.CoTaskMemFree(value)
        }
    }
}
