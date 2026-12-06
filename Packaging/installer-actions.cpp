#define WIN32_LEAN_AND_MEAN
#define NOMINMAX
#define UNICODE
#define _UNICODE
#include <windows.h>
#include <msi.h>
#include <msiquery.h>
#include <shlobj.h>
#include <shobjidl.h>
#include <filesystem>
#include <string>
#include <vector>

namespace fs = std::filesystem;
static constexpr auto selectedDirectoryProperty = L"PC_SELECTED_INSTALLDIR";

static std::wstring Property(MSIHANDLE install, const wchar_t* name) {
    DWORD size = 0;
    wchar_t empty = L'\0';
    if (MsiGetPropertyW(install, name, &empty, &size) != ERROR_MORE_DATA) return L"";
    ++size;
    std::vector<wchar_t> value(size);
    if (MsiGetPropertyW(install, name, value.data(), &size) != ERROR_SUCCESS) return L"";
    return value.data();
}

static fs::path InstallDirectory(fs::path current, fs::path selected) {
    while (!current.empty() && current.filename().empty() && current != current.root_path()) current = current.parent_path();
    while (!selected.empty() && selected.filename().empty() && selected != selected.root_path()) selected = selected.parent_path();
    const auto name = current.filename();
    if (!name.empty() && _wcsicmp(selected.filename().c_str(), name.c_str()) != 0) selected /= name;
    return selected;
}

extern "C" __declspec(dllexport) UINT __stdcall BrowseMsiFolder(MSIHANDLE install) {
    if (MsiSetPropertyW(install, selectedDirectoryProperty, nullptr) != ERROR_SUCCESS) return ERROR_INSTALL_FAILURE;
    const auto initialized = CoInitializeEx(nullptr, COINIT_APARTMENTTHREADED);
    IFileDialog* dialog = nullptr;
    auto result = CoCreateInstance(CLSID_FileOpenDialog, nullptr, CLSCTX_INPROC_SERVER, IID_PPV_ARGS(&dialog));
    if (SUCCEEDED(result)) {
        DWORD options = 0;
        result = dialog->GetOptions(&options);
        if (SUCCEEDED(result)) result = dialog->SetOptions(options | FOS_PICKFOLDERS | FOS_FORCEFILESYSTEM | FOS_PATHMUSTEXIST);
        dialog->SetTitle(L"Choose a folder for Phone Connect");
        const auto current = Property(install, L"INSTALLDIR");
        IShellItem* initial = nullptr;
        if (SUCCEEDED(SHCreateItemFromParsingName(current.c_str(), nullptr, IID_PPV_ARGS(&initial)))) {
            dialog->SetFolder(initial);
            initial->Release();
        }
        if (SUCCEEDED(result)) result = dialog->Show(nullptr);
        IShellItem* selected = nullptr;
        if (SUCCEEDED(result)) result = dialog->GetResult(&selected);
        if (SUCCEEDED(result)) {
            PWSTR path = nullptr;
            result = selected->GetDisplayName(SIGDN_FILESYSPATH, &path);
            if (SUCCEEDED(result)) {
                const auto directory = InstallDirectory(current, path);
                result = HRESULT_FROM_WIN32(MsiSetPropertyW(install, selectedDirectoryProperty, directory.c_str()));
                CoTaskMemFree(path);
            }
            selected->Release();
        }
        dialog->Release();
    }
    if (SUCCEEDED(initialized)) CoUninitialize();
    return SUCCEEDED(result) || result == HRESULT_FROM_WIN32(ERROR_CANCELLED) ? ERROR_SUCCESS : ERROR_INSTALL_FAILURE;
}

extern "C" __declspec(dllexport) UINT __stdcall ShowUninstallGuidance(MSIHANDLE install) {
    if (_wtoi(Property(install, L"UILevel").c_str()) < 3) return ERROR_SUCCESS;
    MessageBoxW(nullptr,
        L"Phone Connect was successfully removed.\r\n\r\n"
        L"You can remove remaining data manually. Paste these paths into File Explorer:\r\n\r\n"
        L"App data (deleting this resets settings and pairings):\r\n%LOCALAPPDATA%\\PhoneConnect\r\n\r\n"
        L"Camera cache only (close camera apps first):\r\n%LOCALAPPDATA%\\PhoneConnect\\camera\r\n\r\n"
        L"Received files (keep any files you need):\r\n%USERPROFILE%\\Downloads\\Phone Connect\r\n\r\n"
        L"ViGEmBus: Settings > Apps > Installed apps >\r\nNefarius Virtual Gamepad Emulation Bus Driver > Uninstall.\r\n"
        L"Only remove ViGEmBus if no other controller apps need it.",
        L"Phone Connect removed", MB_OK | MB_ICONINFORMATION | MB_SETFOREGROUND);
    return ERROR_SUCCESS;
}
