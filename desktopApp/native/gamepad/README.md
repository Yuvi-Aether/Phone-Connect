# Windows GameMode native files

The Windows build runs [build-runtime.ps1](vigem/build-runtime.ps1) to compile the
[Xbox controller bridge](vigem/PhoneConnectGamepad.cpp) and bundle the signed
ViGEmBus installer and its license notices.

The optional [ViGEmBus gamepad check](vigem/README.md) verifies the virtual Xbox
controller through XInput and GameInput.

## Phase 6.1 results on 25 November 2026

- Windows build 26300.9974. The C++ probe compiled and its x64 MSIX passed MakeAppx manifest validation with `inputInjectionBrokered`.
- The JVM launched the unpackaged probe and read its output and exit code. Injector initialization and all sample submissions returned successfully, but Windows Gaming Input stayed at zero devices, and XInput exposed no new slot. The probe returned 4.
- Windows rejected installation of the unsigned MSIX with `0x80073D2B` because the package declares executable activation. Loose registration with a standard publisher identity failed with `0x80073CFF`. The signed MSIX subsequently installed and ran with package identity after the certificate trust issue was resolved. [MSIX signing documentation](https://learn.microsoft.com/en-us/windows/msix/package/sign-msix-package-guide)
- In the signed test, Windows Gaming Input reported `0/0` devices before and after initialization. XInput detected no new slot during the three-second check. The injector accepted subsequent button, stick, and trigger submissions without XInput readback, and the probe exited with code `4`.
- A separate Virtual HID Framework (VHF) driver prototype was prepared for Windows driver testing.

The signed probe used Windows’ built-in controller APIs and a dedicated test signing certificate.

## Bluetooth HID follow-up

- The vivo V2338 registered a Bluetooth HID gamepad on Android API 36 and connected to Windows through the PC’s RZ616 adapter. The temporary Android probe advertised one button and one two-axis stick.
- Windows detected a generic game controller through its built-in Bluetooth and HID support. The Windows joystick reader measured `32767/32767` at center, `0/32767` with button 1 pressed, then `65535/0` with the button released. The final report returned to neutral.
- The user also confirmed that Windows Game Controllers (`joy.cpl`) captured the inputs through its DirectInput controller view. [Microsoft’s controller API documentation](https://learn.microsoft.com/en-us/windows/win32/api/xinput/nf-xinput-xinputgetstate)
- The browser game demo responded to the probe, which the user also confirmed. [Controller game demo](https://end3r.github.io/JavaScript-Game-Controls/)
- XInput reported zero slots throughout the button and stick test. This establishes a Bluetooth HID route for compatible games on the tested devices.
