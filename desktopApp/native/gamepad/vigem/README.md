# ViGEmBus gamepad check

Use this checker on Windows x64 with the signed ViGEmBus driver installed. Extract the entire test kit, open PowerShell in the extracted folder, and run:

~~~powershell
.\ViGEmGamepadCheck.exe
~~~

Keep the GameInput check window focused until the run finishes. The checker creates a temporary Xbox 360 controller. It verifies all 10 buttons and their releases, eight D-pad directions and center, four stick axes, independent and combined triggers, and mixed inputs. A full result shows **XInput 71/71, GameInput 71/71, disconnect PASS**. A successful disconnect releases the XInput slot. If GameInput fails, the console prints diagnostic details for the first missed report.

To inspect the controller in `joy.cpl` or a game, run `.\ViGEmGamepadCheck.exe --demo` and switch to that window during the five-second countdown. The controller appears during the test and is removed when the checker exits. The offline check is `.\ViGEmGamepadCheck.exe --self-test`.

## Build from source

Run `build.ps1 -ViGEmClientSource <path-to-source>` with the C++ desktop tools and Windows SDK 10.0.26100 available. The supplied build uses ViGEmClient revision `b66d02d57e32cc8595369c53418b843e958649b4`. [ViGEmClient source](https://github.com/nefarius/ViGEmClient/tree/b66d02d57e32cc8595369c53418b843e958649b4)
