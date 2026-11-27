#pragma once

#include <windows.h>
#include <GameInput.h>
#include <wrl/client.h>

#include <array>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <stdexcept>
#include <string>
#include <vector>

struct GamepadReport {
    std::uint8_t buttonsLow;
    std::uint8_t buttonsHigh;
    std::uint8_t hat;
    std::int8_t leftX;
    std::int8_t leftY;
    std::int8_t rightX;
    std::int8_t rightY;
    std::uint8_t leftTrigger;
    std::uint8_t rightTrigger;
};

inline constexpr GamepadReport neutral{0, 0, 8, 0, 0, 0, 0, 0, 0};
inline constexpr DWORD reportTimeoutMs = 750;
static_assert(sizeof(GamepadReport) == 9);

struct TestState {
    std::string name;
    GamepadReport report;
};

inline constexpr std::array buttonNames{"A", "B", "X", "Y", "LB", "RB", "View", "Menu", "L3", "R3"};
inline constexpr std::array mappedButtons{
    GameInputGamepadA, GameInputGamepadB, GameInputGamepadX, GameInputGamepadY,
    GameInputGamepadLeftShoulder, GameInputGamepadRightShoulder, GameInputGamepadView,
    GameInputGamepadMenu, GameInputGamepadLeftThumbstick, GameInputGamepadRightThumbstick,
};
inline constexpr std::array mappedHat{
    GameInputGamepadDPadUp,
    GameInputGamepadDPadUp | GameInputGamepadDPadRight,
    GameInputGamepadDPadRight,
    GameInputGamepadDPadDown | GameInputGamepadDPadRight,
    GameInputGamepadDPadDown,
    GameInputGamepadDPadDown | GameInputGamepadDPadLeft,
    GameInputGamepadDPadLeft,
    GameInputGamepadDPadUp | GameInputGamepadDPadLeft,
    GameInputGamepadNone,
};

inline std::vector<TestState> AllStates()
{
    std::vector<TestState> states{{"Neutral", neutral}};
    for (size_t index = 0; index < buttonNames.size(); ++index) {
        GamepadReport report = neutral;
        const unsigned mask = 1u << index;
        report.buttonsLow = static_cast<uint8_t>(mask);
        report.buttonsHigh = static_cast<uint8_t>(mask >> 8);
        states.push_back({buttonNames[index], report});
        states.push_back({std::string(buttonNames[index]) + " released", neutral});
    }
    const std::array directions{"up", "up-right", "right", "down-right", "down", "down-left", "left", "up-left"};
    for (size_t index = 0; index < directions.size(); ++index) {
        GamepadReport report = neutral;
        report.hat = static_cast<uint8_t>(index);
        states.push_back({std::string("D-pad ") + directions[index], report});
    }
    states.push_back({"D-pad centered", neutral});

    const std::array sticks{&GamepadReport::leftX, &GamepadReport::leftY, &GamepadReport::rightX, &GamepadReport::rightY};
    const std::array stickNames{"Left X", "Left Y", "Right X", "Right Y"};
    for (size_t axis = 0; axis < sticks.size(); ++axis) {
        for (int value : {-127, -64, 64, 127, 0}) {
            GamepadReport report = neutral;
            report.*sticks[axis] = static_cast<int8_t>(value);
            states.push_back({std::string(stickNames[axis]) + " " + std::to_string(value), report});
        }
    }
    const std::array triggers{&GamepadReport::leftTrigger, &GamepadReport::rightTrigger};
    const std::array triggerNames{"LT", "RT"};
    for (size_t trigger = 0; trigger < triggers.size(); ++trigger) {
        for (int value : {1, 64, 128, 192, 255, 0}) {
            GamepadReport report = neutral;
            report.*triggers[trigger] = static_cast<uint8_t>(value);
            states.push_back({std::string(triggerNames[trigger]) + " " + std::to_string(value), report});
        }
    }
    states.push_back({"LT and RT at different pressures", {0, 0, 8, 0, 0, 0, 0, 64, 192}});
    states.push_back({"Both triggers fully held", {0, 0, 8, 0, 0, 0, 0, 255, 255}});
    states.push_back({"Release LT while RT remains held", {0, 0, 8, 0, 0, 0, 0, 0, 255}});
    states.push_back({"Release RT while LT remains held", {0, 0, 8, 0, 0, 0, 0, 255, 0}});
    states.push_back({"Both sticks on different diagonals", {0, 0, 8, -64, 96, 96, -64, 0, 0}});
    states.push_back({"All buttons, both sticks, diagonal hat and both triggers", {255, 3, 1, 64, -96, -96, 64, 192, 64}});
    states.push_back({"Return to neutral", neutral});
    states.push_back({"Held input before closing the sender", {9, 2, 5, -64, 96, 96, -64, 128, 255}});
    return states;
}

inline GameInputGamepadState ExpectedGamepad(const GamepadReport& report)
{
    GameInputGamepadState gamepad{};
    gamepad.buttons = mappedHat.at(report.hat);
    const unsigned buttons = report.buttonsLow | (static_cast<unsigned>(report.buttonsHigh) << 8);
    for (size_t index = 0; index < mappedButtons.size(); ++index) {
        if ((buttons & (1u << index)) != 0) gamepad.buttons |= mappedButtons[index];
    }
    gamepad.leftThumbstickX = report.leftX / 127.0f;
    gamepad.leftThumbstickY = -report.leftY / 127.0f;
    gamepad.rightThumbstickX = report.rightX / 127.0f;
    gamepad.rightThumbstickY = -report.rightY / 127.0f;
    gamepad.leftTrigger = report.leftTrigger / 255.0f;
    gamepad.rightTrigger = report.rightTrigger / 255.0f;
    return gamepad;
}

inline void CheckTestStates(const std::vector<TestState>& states)
{
    for (size_t index = 1; index < states.size(); ++index) {
        if (std::memcmp(&states[index - 1].report, &states[index].report, sizeof(GamepadReport)) == 0) {
            throw std::runtime_error("Consecutive states must change a control");
        }
    }
    const GamepadReport combined{255, 3, 1, -127, 127, 127, -127, 64, 255};
    const auto expected = ExpectedGamepad(combined);
    const auto centered = ExpectedGamepad(neutral);
    if (expected.buttons != 0x3e7f || expected.leftThumbstickX != -1.f || expected.leftThumbstickY != -1.f ||
        expected.rightThumbstickX != 1.f || expected.rightThumbstickY != 1.f ||
        expected.leftTrigger != 64.f / 255.f || expected.rightTrigger != 1.f ||
        centered.buttons != GameInputGamepadNone || centered.leftTrigger != 0.f || centered.rightTrigger != 0.f) {
        throw std::runtime_error("GameInput expectation self-check failed");
    }
}

struct GameInputReadback {
    HRESULT status = E_FAIL;
    uint64_t timestamp = 0;
    bool hasState = false;
    GameInputGamepadState state{};
};

inline bool ReadGameInput(IGameInput& input, IGameInputDevice& device, uint64_t after, const GamepadReport& report,
                          GameInputReadback* last = nullptr)
{
    const auto expected = ExpectedGamepad(report);
    const auto timeout = GetTickCount64() + reportTimeoutMs;
    while (GetTickCount64() < timeout) {
        Microsoft::WRL::ComPtr<IGameInputReading> reading;
        GameInputReadback snapshot;
        snapshot.status = input.GetCurrentReading(GameInputKindGamepad, &device, &reading);
        if (SUCCEEDED(snapshot.status) && reading) {
            snapshot.timestamp = reading->GetTimestamp();
            snapshot.hasState = reading->GetGamepadState(&snapshot.state);
        }
        if (last) *last = snapshot;
        const auto& actual = snapshot.state;
        if (snapshot.hasState && snapshot.timestamp >= after &&
            actual.buttons == expected.buttons &&
            std::abs(actual.leftThumbstickX - expected.leftThumbstickX) < 0.01f &&
            std::abs(actual.leftThumbstickY - expected.leftThumbstickY) < 0.01f &&
            std::abs(actual.rightThumbstickX - expected.rightThumbstickX) < 0.01f &&
            std::abs(actual.rightThumbstickY - expected.rightThumbstickY) < 0.01f &&
            std::abs(actual.leftTrigger - expected.leftTrigger) < 0.002f &&
            std::abs(actual.rightTrigger - expected.rightTrigger) < 0.002f) return true;
        Sleep(5);
    }
    return false;
}
