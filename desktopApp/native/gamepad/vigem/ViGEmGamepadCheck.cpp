#define WIN32_LEAN_AND_MEAN
#define NOMINMAX
#include <windows.h>
#include <Xinput.h>
#include <ViGEm/Client.h>

#include <iostream>
#include <memory>
#include <sstream>

#include "../GamepadCheckStates.h"

using Microsoft::WRL::ComPtr;

// XInput leaves reserved button bits unspecified.
constexpr WORD xboxButtonMask = 0xf3ff;
constexpr std::array<WORD, 10> xboxButtons{
    XINPUT_GAMEPAD_A, XINPUT_GAMEPAD_B, XINPUT_GAMEPAD_X, XINPUT_GAMEPAD_Y,
    XINPUT_GAMEPAD_LEFT_SHOULDER, XINPUT_GAMEPAD_RIGHT_SHOULDER, XINPUT_GAMEPAD_BACK,
    XINPUT_GAMEPAD_START, XINPUT_GAMEPAD_LEFT_THUMB, XINPUT_GAMEPAD_RIGHT_THUMB,
};
constexpr std::array<WORD, 9> xboxHat{
    XINPUT_GAMEPAD_DPAD_UP,
    XINPUT_GAMEPAD_DPAD_UP | XINPUT_GAMEPAD_DPAD_RIGHT,
    XINPUT_GAMEPAD_DPAD_RIGHT,
    XINPUT_GAMEPAD_DPAD_DOWN | XINPUT_GAMEPAD_DPAD_RIGHT,
    XINPUT_GAMEPAD_DPAD_DOWN,
    XINPUT_GAMEPAD_DPAD_DOWN | XINPUT_GAMEPAD_DPAD_LEFT,
    XINPUT_GAMEPAD_DPAD_LEFT,
    XINPUT_GAMEPAD_DPAD_UP | XINPUT_GAMEPAD_DPAD_LEFT,
    0,
};

SHORT XboxAxis(int sample)
{
    const double fullTravel = sample < 0 ? 32768.0 : 32767.0;
    return static_cast<SHORT>(std::lround(sample * fullTravel / 127.0));
}

XUSB_REPORT XboxReport(const GamepadReport& state)
{
    WORD buttons = xboxHat.at(state.hat);
    const unsigned bits = state.buttonsLow | (static_cast<unsigned>(state.buttonsHigh) << 8);
    for (size_t index = 0; index < xboxButtons.size(); ++index) {
        if ((bits & (1u << index)) != 0) buttons |= xboxButtons[index];
    }
    return {buttons, state.leftTrigger, state.rightTrigger,
            XboxAxis(state.leftX), XboxAxis(-state.leftY),
            XboxAxis(state.rightX), XboxAxis(-state.rightY)};
}

bool MatchesXInput(const XINPUT_GAMEPAD& actual, const XUSB_REPORT& expected)
{
    return (actual.wButtons & xboxButtonMask) == expected.wButtons &&
           actual.sThumbLX == expected.sThumbLX && actual.sThumbLY == expected.sThumbLY &&
           actual.sThumbRX == expected.sThumbRX && actual.sThumbRY == expected.sThumbRY &&
           actual.bLeftTrigger == expected.bLeftTrigger && actual.bRightTrigger == expected.bRightTrigger;
}

void CheckXboxMapping()
{
    const auto xbox = XboxReport({255, 3, 1, -127, 127, 127, -127, 64, 255});
    const auto centered = XboxReport(neutral);
    if (xbox.wButtons != 0xf3f9 || xbox.sThumbLX != -32768 || xbox.sThumbLY != -32768 ||
        xbox.sThumbRX != 32767 || xbox.sThumbRY != 32767 ||
        xbox.bLeftTrigger != 64 || xbox.bRightTrigger != 255 ||
        centered.wButtons || centered.bLeftTrigger || centered.bRightTrigger ||
        centered.sThumbLX || centered.sThumbLY || centered.sThumbRX || centered.sThumbRY) {
        throw std::runtime_error("Xbox report mapping self-check failed");
    }
    XINPUT_GAMEPAD reservedOnly{};
    reservedOnly.wButtons = 0x0400;
    if (!MatchesXInput(reservedOnly, centered) || MatchesXInput(reservedOnly, xbox)) {
        throw std::runtime_error("XInput reserved-button self-check failed");
    }
}

void RequireSuccess(VIGEM_ERROR result, const char* operation)
{
    if (VIGEM_SUCCESS(result)) return;
    std::ostringstream message;
    message << operation << " failed with ViGEmClient status 0x" << std::hex << result;
    throw std::runtime_error(message.str());
}

class VirtualPad {
public:
    VirtualPad() = default;
    VirtualPad(const VirtualPad&) = delete;
    VirtualPad& operator=(const VirtualPad&) = delete;

    ~VirtualPad()
    {
        if (attached) {
            vigem_target_x360_update(client, target, {});
            vigem_target_remove(client, target);
        }
        if (target) vigem_target_free(target);
        if (connected) vigem_disconnect(client);
        if (client) vigem_free(client);
    }

    DWORD Open()
    {
        client = vigem_alloc();
        if (!client) throw std::runtime_error("Could not allocate the ViGEmClient connection");
        RequireSuccess(vigem_connect(client), "Connecting to the installed ViGEmBus");
        connected = true;

        target = vigem_target_x360_alloc();
        if (!target) throw std::runtime_error("Could not allocate a virtual Xbox 360 controller");
        RequireSuccess(vigem_target_add(client, target), "Adding the virtual Xbox 360 controller");
        attached = true;

        const auto deadline = GetTickCount64() + 3000;
        do {
            ULONG slot = XUSER_MAX_COUNT;
            XINPUT_STATE state{};
            if (VIGEM_SUCCESS(vigem_target_x360_get_user_index(client, target, &slot)) &&
                slot < XUSER_MAX_COUNT && XInputGetState(slot, &state) == ERROR_SUCCESS) return slot;
            Sleep(15);
        } while (GetTickCount64() < deadline);
        throw std::runtime_error("ViGEmBus added a device, but no XInput slot appeared for it");
    }

    void Send(XUSB_REPORT report) const
    {
        RequireSuccess(vigem_target_x360_update(client, target, report), "Sending an Xbox 360 report");
    }

    void Remove()
    {
        RequireSuccess(vigem_target_remove(client, target), "Removing the virtual Xbox 360 controller");
        attached = false;
    }

private:
    PVIGEM_CLIENT client = nullptr;
    PVIGEM_TARGET target = nullptr;
    bool connected = false;
    bool attached = false;
};

class GameInputWindow {
public:
    explicit GameInputWindow(bool enabled)
    {
        if (!enabled) return;
        window = CreateWindowExW(0, L"STATIC", L"Keep this window focused for the GameInput check.",
                                 WS_VISIBLE | WS_CAPTION | WS_SYSMENU | SS_CENTER,
                                 CW_USEDEFAULT, CW_USEDEFAULT, 420, 100, nullptr, nullptr,
                                 GetModuleHandleW(nullptr), nullptr);
        if (!window) return;
        SetForegroundWindow(window);
        if (Focused()) return;

        std::cout << "Click the GameInput check window to give it focus.\n";
        const auto deadline = GetTickCount64() + 10000;
        while (!Focused() && GetTickCount64() < deadline) {
            PumpMessages();
            Sleep(20);
        }
    }

    ~GameInputWindow()
    {
        if (window) DestroyWindow(window);
    }

    GameInputWindow(const GameInputWindow&) = delete;
    GameInputWindow& operator=(const GameInputWindow&) = delete;

    bool Focused() const
    {
        return window && GetForegroundWindow() == window;
    }

    void PumpMessages() const
    {
        if (!window) return;
        MSG message{};
        while (PeekMessageW(&message, window, 0, 0, PM_REMOVE)) {
            TranslateMessage(&message);
            DispatchMessageW(&message);
        }
        if (!IsWindow(window)) throw std::runtime_error("The GameInput check window was closed.");
    }

private:
    HWND window = nullptr;
};

struct GameInputDevices {
    std::array<ComPtr<IGameInputDevice>, XUSER_MAX_COUNT + 1> devices;
    size_t count = 0;
};

void CALLBACK RecordXboxDevice(GameInputCallbackToken, void* context, IGameInputDevice* device,
                               uint64_t, GameInputDeviceStatus status, GameInputDeviceStatus)
{
    auto& snapshot = *static_cast<GameInputDevices*>(context);
    const auto* info = device->GetDeviceInfo();
    if ((status & GameInputDeviceConnected) != 0 && info &&
        info->vendorId == 0x045e && info->productId == 0x028e && snapshot.count < snapshot.devices.size()) {
        snapshot.devices[snapshot.count++] = device;
    }
}

GameInputDevices SnapshotXboxDevices(IGameInput& input)
{
    GameInputDevices snapshot;
    GameInputCallbackToken callback{};
    if (SUCCEEDED(input.RegisterDeviceCallback(nullptr, GameInputKindGamepad, GameInputDeviceConnected,
                                               GameInputBlockingEnumeration, &snapshot, RecordXboxDevice, &callback))) {
        input.UnregisterCallback(callback, UINT64_MAX);
    }
    return snapshot;
}

ComPtr<IGameInputDevice> FindNewXboxDevice(IGameInput& input, const GameInputDevices& before)
{
    const auto deadline = GetTickCount64() + 2000;
    do {
        const auto after = SnapshotXboxDevices(input);
        ComPtr<IGameInputDevice> found;
        for (size_t index = 0; index < after.count; ++index) {
            const auto& id = after.devices[index]->GetDeviceInfo()->deviceId;
            bool alreadyPresent = false;
            for (size_t original = 0; original < before.count; ++original) {
                const auto& prior = before.devices[original]->GetDeviceInfo()->deviceId;
                if (std::memcmp(&id, &prior, sizeof(id)) == 0) alreadyPresent = true;
            }
            if (!alreadyPresent) {
                if (found) return {};
                found = after.devices[index];
            }
        }
        if (found) return found;
        Sleep(20);
    } while (GetTickCount64() < deadline);
    return {};
}

bool SendAndCheckXInput(const VirtualPad& pad, DWORD slot, const XUSB_REPORT& expected)
{
    const auto deadline = GetTickCount64() + reportTimeoutMs;
    XINPUT_STATE state{};
    DWORD status = ERROR_DEVICE_NOT_CONNECTED;
    do {
        // ViGEmBus can drop a report when no USB read is pending.
        pad.Send(expected);
        status = XInputGetState(slot, &state);
        if (status == ERROR_SUCCESS && MatchesXInput(state.Gamepad, expected)) return true;
        Sleep(5);
    } while (GetTickCount64() < deadline);
    std::cout << "  XInput readback status=" << status;
    if (status == ERROR_SUCCESS) {
        const auto& actual = state.Gamepad;
        std::cout << " packet=" << state.dwPacketNumber << " buttons=0x" << std::hex << actual.wButtons << std::dec
                  << " sticks=(" << actual.sThumbLX << ',' << actual.sThumbLY << ','
                  << actual.sThumbRX << ',' << actual.sThumbRY << ") triggers=("
                  << +actual.bLeftTrigger << ',' << +actual.bRightTrigger << ')';
    }
    std::cout << '\n';
    return false;
}

bool CheckUnplugged(DWORD slot)
{
    const auto deadline = GetTickCount64() + 3000;
    do {
        XINPUT_STATE state{};
        if (XInputGetState(slot, &state) == ERROR_DEVICE_NOT_CONNECTED) return true;
        Sleep(10);
    } while (GetTickCount64() < deadline);
    return false;
}

int RunChecks(std::vector<TestState> states)
{
    states.push_back({"Before disconnect, controls released", neutral});
    ComPtr<IGameInput> input;
    if (FAILED(GameInputCreate(&input))) input.Reset();
    const GameInputWindow focusWindow(input.Get() != nullptr);
    const auto before = input ? SnapshotXboxDevices(*input.Get()) : GameInputDevices{};

    VirtualPad pad;
    const DWORD slot = pad.Open();
    const auto gamepad = input ? FindNewXboxDevice(*input.Get(), before) : ComPtr<IGameInputDevice>{};
    std::cout << "Created a virtual Xbox 360 controller at XInput slot " << slot << ".\n";
    if (!gamepad) std::cerr << "GameInput did not identify a new Xbox 360 controller.\n";

    size_t xinputPassed = 0;
    size_t gameInputPassed = 0;
    bool reportedGameInputFailure = false;
    for (size_t index = 0; index < states.size(); ++index) {
        focusWindow.PumpMessages();
        const auto& test = states[index];
        const auto report = XboxReport(test.report);
        const uint64_t after = gamepad && index != 0 ? input->GetCurrentTimestamp() : 0;
        const bool xinput = SendAndCheckXInput(pad, slot, report);
        GameInputReadback readback;
        const bool gameInput = gamepad && ReadGameInput(*input.Get(), *gamepad.Get(), after, test.report, &readback);
        xinputPassed += xinput;
        gameInputPassed += gameInput;
        std::cout << test.name << " | XInput " << (xinput ? "PASS" : "FAIL")
                  << " | GameInput " << (gamepad ? (gameInput ? "PASS" : "FAIL") : "UNAVAILABLE") << '\n';
        if (gamepad && !gameInput && !reportedGameInputFailure) {
            reportedGameInputFailure = true;
            std::cout << "  GameInput readback status=0x" << std::hex << readback.status << std::dec
                      << " focused=" << (focusWindow.Focused() ? "yes" : "no")
                      << " timestamp=" << readback.timestamp << " required=" << after;
            if (readback.hasState) {
                const auto& actual = readback.state;
                std::cout << " buttons=0x" << std::hex << actual.buttons << std::dec
                          << " sticks=(" << actual.leftThumbstickX << ',' << actual.leftThumbstickY << ','
                          << actual.rightThumbstickX << ',' << actual.rightThumbstickY << ") triggers=("
                          << actual.leftTrigger << ',' << actual.rightTrigger << ')';
            }
            std::cout << '\n';
        }
    }
    pad.Remove();
    const bool unplugged = CheckUnplugged(slot);
    std::cout << "XInput " << xinputPassed << '/' << states.size()
              << ", GameInput " << gameInputPassed << '/' << states.size()
              << ", disconnect " << (unplugged ? "PASS" : "FAIL") << '\n';
    if (!unplugged || xinputPassed != states.size()) return 3;
    if (gameInputPassed != states.size()) return 4;
    return 0;
}

int main(int argc, char** argv)
{
    try {
        const auto states = AllStates();
        CheckTestStates(states);
        CheckXboxMapping();
        if (argc == 2 && std::strcmp(argv[1], "--self-test") == 0) {
            std::cout << "Verified Xbox mapping for the controller test and prepared "
                      << states.size() + 1 << " live test states.\n";
            return 0;
        }
        const bool demo = argc == 2 && std::strcmp(argv[1], "--demo") == 0;
        if (argc != 1 && !demo) {
            std::cerr << "Usage: ViGEmGamepadCheck.exe [--self-test | --demo]\n";
            return 2;
        }
        if (!demo) return RunChecks(states);

        VirtualPad pad;
        const auto slot = pad.Open();
        std::cout << "XInput slot " << slot << " ready. Focus Game Controllers or your game. Starting in five seconds.\n";
        Sleep(5000);
        for (const auto& state : states) {
            std::cout << state.name << std::endl;
            pad.Send(XboxReport(state.report));
            Sleep(700);
        }
        pad.Send({});
        pad.Remove();
        return 0;
    } catch (const std::exception& error) {
        std::cerr << error.what() << '\n';
        return 1;
    }
}
