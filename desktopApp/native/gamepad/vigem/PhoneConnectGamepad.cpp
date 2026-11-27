#include <Windows.h>
#include <ViGEm/Client.h>
#include <cstring>
#include <memory>
#include <new>

namespace {
struct Gamepad {
    PVIGEM_CLIENT client = vigem_alloc();
    PVIGEM_TARGET target = vigem_target_x360_alloc();
    bool connected = false;
    bool attached = false;

    ~Gamepad()
    {
        if (attached) {
            vigem_target_x360_update(client, target, {});
            vigem_target_remove(client, target);
        }
        if (target) vigem_target_free(target);
        if (connected) vigem_disconnect(client);
        if (client) vigem_free(client);
    }
};
}

extern "C" __declspec(dllexport) int gamepadDriverReady()
{
    const auto client = vigem_alloc();
    if (!client) return 0;
    const auto connected = VIGEM_SUCCESS(vigem_connect(client));
    if (connected) vigem_disconnect(client);
    vigem_free(client);
    return connected;
}

extern "C" __declspec(dllexport) Gamepad* openGamepad()
{
    auto pad = std::unique_ptr<Gamepad>(new (std::nothrow) Gamepad);
    if (!pad || !pad->client || !pad->target) return nullptr;
    pad->connected = VIGEM_SUCCESS(vigem_connect(pad->client));
    if (!pad->connected) return nullptr;
    pad->attached = VIGEM_SUCCESS(vigem_target_add(pad->client, pad->target));
    return pad->attached ? pad.release() : nullptr;
}

extern "C" __declspec(dllexport) int writeGamepad(Gamepad* pad, const unsigned char* bytes)
{
    XUSB_REPORT report{};
    static_assert(sizeof(report) == 12);
    std::memcpy(&report, bytes, sizeof(report));
    return VIGEM_SUCCESS(vigem_target_x360_update(pad->client, pad->target, report));
}

extern "C" __declspec(dllexport) void closeGamepad(Gamepad* pad)
{
    delete pad;
}
