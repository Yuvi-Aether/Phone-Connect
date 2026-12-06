#include "installer-actions.cpp"
#include <cassert>
#include <iostream>

int wmain(int argc, wchar_t** argv) {
    assert(InstallDirectory(L"C:\\Apps\\Phone Connect\\", L"D:\\Tools") == L"D:\\Tools\\Phone Connect");
    assert(InstallDirectory(L"C:\\Apps\\Phone Connect", L"D:\\") == L"D:\\Phone Connect");
    assert(InstallDirectory(L"C:\\Apps\\Phone Connect", L"D:\\PHONE CONNECT\\") == L"D:\\PHONE CONNECT");
    assert(InstallDirectory(L"C:\\Apps\\Phone Connect", L"\\\\server\\share\\") == L"\\\\server\\share\\Phone Connect");
    assert(InstallDirectory(L"C:\\Apps\\Phone Connect", L"D:\\My Phone Connect") == L"D:\\My Phone Connect\\Phone Connect");
    assert(InstallDirectory(L"C:\\Apps\\Phone Connect", L"D:\\Tools\\") == L"D:\\Tools\\Phone Connect");
    std::cout << "Six installer directory checks passed.\n";
    if (argc == 2) {
        MsiSetInternalUI(INSTALLUILEVEL_NONE, nullptr);
        MSIHANDLE install = 0;
        assert(MsiOpenPackageExW(argv[1], MSIOPENPACKAGEFLAGS_IGNOREMACHINESTATE, &install) == ERROR_SUCCESS);
        const auto database = MsiGetActiveDatabase(install);
        assert(database != 0);
        MSIHANDLE view = 0;
        assert(MsiDatabaseOpenViewW(database,
            L"SELECT `Argument` FROM `ControlEvent` WHERE `Dialog_` = 'InstallDirDlg' AND `Control_` = 'ChangeFolder' AND `Event` = 'NewDialog'",
            &view) == ERROR_SUCCESS);
        assert(MsiViewExecute(view, 0) == ERROR_SUCCESS);
        MSIHANDLE record = 0;
        assert(MsiViewFetch(view, &record) == ERROR_NO_MORE_ITEMS);
        MsiCloseHandle(view);
        MsiCloseHandle(database);
        assert(MsiSetPropertyW(install, L"UILevel", L"2") == ERROR_SUCCESS);
        assert(Property(install, L"UILevel") == L"2");
        assert(Property(install, L"PC_MISSING_TEST_PROPERTY").empty());
        for (auto action : {L"CostInitialize", L"FileCost", L"CostFinalize"}) {
            assert(MsiDoActionW(install, action) == ERROR_SUCCESS);
        }
        const auto initial = Property(install, L"INSTALLDIR");
        assert(!initial.empty());
        const auto selected = InstallDirectory(initial, fs::current_path() / L"Selected Install Folder");
        assert(MsiSetPropertyW(install, selectedDirectoryProperty, selected.c_str()) == ERROR_SUCCESS);
        assert(Property(install, selectedDirectoryProperty) == selected.wstring());
        assert(MsiSetPropertyW(install, L"INSTALLDIR", Property(install, selectedDirectoryProperty).c_str()) == ERROR_SUCCESS);
        assert(MsiSetTargetPathW(install, L"INSTALLDIR", Property(install, L"INSTALLDIR").c_str()) == ERROR_SUCCESS);
        wchar_t target[32768];
        DWORD size = 32768;
        assert(MsiGetTargetPathW(install, L"INSTALLDIR", target, &size) == ERROR_SUCCESS);
        assert(fs::path(target).parent_path() == selected);
        assert(MsiSetPropertyW(install, selectedDirectoryProperty, nullptr) == ERROR_SUCCESS);
        assert(Property(install, selectedDirectoryProperty).empty());
        assert(Property(install, L"INSTALLDIR") == std::wstring(target));
        MsiCloseHandle(install);
        std::cout << "MSI dialog safety, property reads, selected path, resolved installation target, and cancellation checks passed.\n";
    }
}
