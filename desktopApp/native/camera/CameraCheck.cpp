// DirectShow consumer check: enumerate the installed device, capture a frame, then verify blackout.
#include <windows.h>
#include <dshow.h>
#include <wrl/client.h>
#include <vector>
#include <stdexcept>
#include <cstdio>
#include <algorithm>

using Microsoft::WRL::ComPtr;

MIDL_INTERFACE("6B652FFF-11FE-4FCE-92AD-0266B5D7C78F") ISampleGrabber : public IUnknown {
    virtual HRESULT STDMETHODCALLTYPE SetOneShot(BOOL) = 0;
    virtual HRESULT STDMETHODCALLTYPE SetMediaType(const AM_MEDIA_TYPE*) = 0;
    virtual HRESULT STDMETHODCALLTYPE GetConnectedMediaType(AM_MEDIA_TYPE*) = 0;
    virtual HRESULT STDMETHODCALLTYPE SetBufferSamples(BOOL) = 0;
    virtual HRESULT STDMETHODCALLTYPE GetCurrentBuffer(long*, long*) = 0;
    virtual HRESULT STDMETHODCALLTYPE GetCurrentSample(IMediaSample**) = 0;
    virtual HRESULT STDMETHODCALLTYPE SetCallback(IUnknown*, long) = 0;
};

static void check(HRESULT hr, const char* operation) {
    if (FAILED(hr)) {
        char message[256];
        sprintf_s(message, "%s failed: 0x%08lx", operation, static_cast<unsigned long>(hr));
        throw std::runtime_error(message);
    }
}

static ComPtr<IBaseFilter> cameraDevice() {
    ComPtr<ICreateDevEnum> devices;
    check(CoCreateInstance(CLSID_SystemDeviceEnum, nullptr, CLSCTX_INPROC_SERVER, IID_PPV_ARGS(&devices)), "Device enumerator");
    ComPtr<IEnumMoniker> entries;
    check(devices->CreateClassEnumerator(CLSID_VideoInputDeviceCategory, &entries, 0), "Camera enumeration");
    if (!entries) throw std::runtime_error("No camera devices registered");
    ComPtr<IMoniker> entry;
    while (entries->Next(1, entry.ReleaseAndGetAddressOf(), nullptr) == S_OK) {
        ComPtr<IPropertyBag> properties;
        check(entry->BindToStorage(nullptr, nullptr, IID_PPV_ARGS(&properties)), "Camera properties");
        VARIANT name; VariantInit(&name);
        const HRESULT hr = properties->Read(L"FriendlyName", &name, nullptr);
        const bool matches = SUCCEEDED(hr) && name.vt == VT_BSTR && wcscmp(name.bstrVal, L"Phone Connect Camera") == 0;
        VariantClear(&name);
        if (matches) {
            ComPtr<IBaseFilter> device;
            check(entry->BindToObject(nullptr, nullptr, IID_PPV_ARGS(&device)), "Open Phone Connect Camera");
            return device;
        }
    }
    throw std::runtime_error("Phone Connect Camera did not enumerate");
}

static bool frameMatches(ISampleGrabber* grabber, bool live) {
    long size = 0;
    if (FAILED(grabber->GetCurrentBuffer(&size, nullptr)) || size != 640 * 480 * 3) return false;
    std::vector<unsigned char> bytes(size);
    if (FAILED(grabber->GetCurrentBuffer(&size, reinterpret_cast<long*>(bytes.data())))) return false;
    if (!live) return std::all_of(bytes.begin(), bytes.end(), [](unsigned char b) { return b == 0; });
    for (size_t i = 0; i < bytes.size(); i += 3) {
        if (bytes[i] != 17 || bytes[i + 1] != 55 || bytes[i + 2] != 211) return false;
    }
    return true;
}

int wmain(int argc, wchar_t** argv) {
    if (argc != 2) { std::fprintf(stderr, "Usage: CameraCheck.exe camera.dll\n"); return 2; }
    const bool liveOnly = wcscmp(argv[1], L"--live") == 0;
    check(CoInitializeEx(nullptr, COINIT_MULTITHREADED), "COM initialization");
    struct ComCleanup { ~ComCleanup() { CoUninitialize(); } } cleanup;
    int result = 1;
    try {
        auto device = cameraDevice();
        ComPtr<IGraphBuilder> graph;
        check(CoCreateInstance(CLSID_FilterGraph, nullptr, CLSCTX_INPROC_SERVER, IID_PPV_ARGS(&graph)), "Capture graph");
        ComPtr<ICaptureGraphBuilder2> builder;
        check(CoCreateInstance(CLSID_CaptureGraphBuilder2, nullptr, CLSCTX_INPROC_SERVER, IID_PPV_ARGS(&builder)), "Graph builder");
        check(builder->SetFiltergraph(graph.Get()), "Set capture graph");
        check(graph->AddFilter(device.Get(), L"Phone Connect Camera"), "Add camera");
        const CLSID sampleClsid = {0xC1F400A0, 0x3F08, 0x11D3, {0x9F, 0x0B, 0x00, 0x60, 0x08, 0x03, 0x9E, 0x37}};
        ComPtr<IBaseFilter> sampleFilter;
        check(CoCreateInstance(sampleClsid, nullptr, CLSCTX_INPROC_SERVER, IID_PPV_ARGS(&sampleFilter)), "Sample grabber");
        ComPtr<ISampleGrabber> samples;
        check(sampleFilter.As(&samples), "Sample interface");
        AM_MEDIA_TYPE format = {};
        format.majortype = MEDIATYPE_Video;
        format.subtype = MEDIASUBTYPE_RGB24;
        check(samples->SetMediaType(&format), "RGB format");
        check(samples->SetBufferSamples(TRUE), "Sample buffering");
        check(graph->AddFilter(sampleFilter.Get(), L"Test samples"), "Add sample reader");
        ComPtr<IBaseFilter> sink;
        const CLSID nullClsid = {0xC1F400A4, 0x3F08, 0x11D3, {0x9F, 0x0B, 0x00, 0x60, 0x08, 0x03, 0x9E, 0x37}};
        check(CoCreateInstance(nullClsid, nullptr, CLSCTX_INPROC_SERVER, IID_PPV_ARGS(&sink)), "Null renderer");
        check(graph->AddFilter(sink.Get(), L"Test sink"), "Add sink");
        check(builder->RenderStream(&PIN_CATEGORY_CAPTURE, &MEDIATYPE_Video, device.Get(), sampleFilter.Get(), sink.Get()), "Connect camera stream");
        AM_MEDIA_TYPE connected = {};
        check(samples->GetConnectedMediaType(&connected), "Camera output format");
        const auto* video = reinterpret_cast<VIDEOINFOHEADER*>(connected.pbFormat);
        const bool correctFormat = connected.formattype == FORMAT_VideoInfo && connected.cbFormat >= sizeof(VIDEOINFOHEADER) &&
            video && video->bmiHeader.biWidth == 640 && video->bmiHeader.biHeight == 480 && video->AvgTimePerFrame <= 166667;
        CoTaskMemFree(connected.pbFormat);
        if (connected.pUnk) connected.pUnk->Release();
        if (!correctFormat) throw std::runtime_error("Expected 640x480 camera format at a 60 fps target");
        ComPtr<IMediaControl> control;
        check(graph.As(&control), "Media control");
        check(control->Run(), "Start capture");
        if (liveOnly) {
            bool received = false;
            for (int i = 0; i < 60 && !received; ++i) {
                long size = 0;
                if (SUCCEEDED(samples->GetCurrentBuffer(&size, nullptr)) && size == 640 * 480 * 3) {
                    std::vector<unsigned char> pixels(size);
                    if (SUCCEEDED(samples->GetCurrentBuffer(&size, reinterpret_cast<long*>(pixels.data()))))
                        received = std::any_of(pixels.begin(), pixels.end(), [](unsigned char b) { return b != 0; });
                }
                if (!received) Sleep(50);
            }
            check(control->Stop(), "Stop live consumer");
            if (!received) throw std::runtime_error("No live non-black camera frame received");
            std::puts("PASS: installed camera enumerated and live 640x480 phone video reached the DirectShow consumer.");
            return 0;
        }
        bool idle = false;
        for (int i = 0; i < 60 && !(idle = frameMatches(samples.Get(), false)); ++i) Sleep(50);
        if (!idle) throw std::runtime_error("Camera must open with black output before sharing starts");
        HMODULE dll = LoadLibraryW(argv[1]);
        if (!dll) throw std::runtime_error("Cannot load camera sender DLL");
        auto create = reinterpret_cast<void* (__cdecl*)(int, int, float)>(GetProcAddress(dll, "scCreateCamera"));
        auto send = reinterpret_cast<void (__cdecl*)(void*, const void*)>(GetProcAddress(dll, "scSendFrame"));
        auto destroy = reinterpret_cast<void (__cdecl*)(void*)>(GetProcAddress(dll, "scDeleteCamera"));
        if (!create || !send || !destroy) throw std::runtime_error("Camera sender exports missing");
        void* camera = create(640, 480, 30.0f);
        if (!camera) throw std::runtime_error("Cannot create sender; stop active Webcam sessions first");
        std::vector<unsigned char> pixels(640 * 480 * 3);
        for (size_t i = 0; i < pixels.size(); i += 3) { pixels[i] = 17; pixels[i + 1] = 55; pixels[i + 2] = 211; }
        bool live = false;
        for (int i = 0; i < 90 && !live; ++i) { send(camera, pixels.data()); Sleep(33); live = frameMatches(samples.Get(), true); }
        destroy(camera);
        if (!live) throw std::runtime_error("Consumer did not receive the expected live BGR frame");
        bool stopped = false;
        for (int i = 0; i < 60 && !(stopped = frameMatches(samples.Get(), false)); ++i) Sleep(50);
        check(control->Stop(), "Stop capture");
        if (!stopped) throw std::runtime_error("Consumer retained camera pixels after Stop");
        std::puts("PASS: device enumerated; idle black; live 640x480 BGR frame captured; Stop cleared output.");
        result = 0;
    } catch (const std::exception& error) { std::fprintf(stderr, "%s\n", error.what()); }
    return result;
}
