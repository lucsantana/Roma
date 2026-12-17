// SPDX-License-Identifier: GPL-3.0-or-later
// Bluetooth LE central for Meshtastic radios on Windows (WinRT), exposed to org.roma.desktop.radio.WinBle.
// Blocking calls on a multithreaded apartment keep the JNI surface small; Kotlin runs them off the UI thread.
#include <jni.h>
#include <winrt/Windows.Foundation.h>
#include <winrt/Windows.Foundation.Collections.h>
#include <winrt/Windows.Devices.Bluetooth.h>
#include <winrt/Windows.Devices.Bluetooth.Advertisement.h>
#include <winrt/Windows.Devices.Bluetooth.GenericAttributeProfile.h>
#include <winrt/Windows.Devices.Enumeration.h>
#include <winrt/Windows.Storage.Streams.h>
#include <windows.h>
#include <map>
#include <mutex>
#include <string>
#include <vector>

using namespace winrt;
using namespace Windows::Devices::Bluetooth;
using namespace Windows::Devices::Bluetooth::Advertisement;
using namespace Windows::Devices::Bluetooth::GenericAttributeProfile;
using namespace Windows::Devices::Enumeration;
using namespace Windows::Storage::Streams;

namespace {
const guid SERVICE{0x6ba1b218, 0x15a8, 0x461f, {0x9f, 0xa8, 0x5d, 0xca, 0xe2, 0x73, 0xea, 0xfd}};
const guid FROM_RADIO{0x2c55e69e, 0x4993, 0x11ed, {0xb8, 0x78, 0x02, 0x42, 0xac, 0x12, 0x00, 0x02}};
const guid TO_RADIO{0xf75c76d2, 0x129e, 0x4dad, {0xa1, 0xdd, 0x78, 0x66, 0x12, 0x44, 0x01, 0xe7}};

struct Radio {
    BluetoothLEDevice device{nullptr};
    GattDeviceService service{nullptr};
    GattCharacteristic from{nullptr};
    GattCharacteristic to{nullptr};
};

thread_local std::string lastError;

void apartment() {
    try { init_apartment(apartment_type::multi_threaded); } catch (...) { }
}

std::string narrow(hstring const& text) { return to_string(text); }

jbyteArray bytes(JNIEnv* env, IBuffer const& buffer) {
    auto reader = DataReader::FromBuffer(buffer);
    std::vector<uint8_t> data(buffer.Length());
    if (!data.empty()) reader.ReadBytes(data);
    auto result = env->NewByteArray(static_cast<jsize>(data.size()));
    if (result && !data.empty()) env->SetByteArrayRegion(result, 0, static_cast<jsize>(data.size()), reinterpret_cast<const jbyte*>(data.data()));
    return result;
}

Radio* radio(jlong handle) { return reinterpret_cast<Radio*>(handle); }
}

extern "C" {

JNIEXPORT jstring JNICALL Java_org_roma_desktop_radio_WinBle_lastError(JNIEnv* env, jobject) {
    return env->NewStringUTF(lastError.c_str());
}

/** Active scan for radios advertising the Meshtastic service. Returns "address\tname" lines. */
JNIEXPORT jobjectArray JNICALL Java_org_roma_desktop_radio_WinBle_scan(JNIEnv* env, jobject, jint seconds) {
    apartment();
    std::mutex lock;
    std::map<uint64_t, std::string> found;
    std::vector<std::string> lines;
    try {
        BluetoothLEAdvertisementWatcher watcher;
        watcher.ScanningMode(BluetoothLEScanningMode::Active);
        auto token = watcher.Received([&](auto const&, BluetoothLEAdvertisementReceivedEventArgs const& args) {
            std::string name = narrow(args.Advertisement().LocalName());
            bool meshtastic = false;
            for (auto const& uuid : args.Advertisement().ServiceUuids()) if (uuid == SERVICE) meshtastic = true;
            std::lock_guard<std::mutex> guard(lock);
            auto at = found.find(args.BluetoothAddress());
            if (meshtastic) { if (at == found.end() || (at->second.empty() && !name.empty())) found[args.BluetoothAddress()] = name; }
            else if (at != found.end() && at->second.empty() && !name.empty()) at->second = name;  // scan response with the name
        });
        watcher.Start();
        Sleep(static_cast<DWORD>(seconds) * 1000);
        watcher.Stop();
        watcher.Received(token);
        if (watcher.Status() == BluetoothLEAdvertisementWatcherStatus::Aborted) lastError = "Bluetooth desligado ou indisponível.";
    } catch (hresult_error const& e) {
        lastError = narrow(e.message());
        return nullptr;
    }
    std::lock_guard<std::mutex> guard(lock);
    auto result = env->NewObjectArray(static_cast<jsize>(found.size()), env->FindClass("java/lang/String"), nullptr);
    jsize i = 0;
    for (auto const& [address, name] : found) {
        std::string line = std::to_string(address) + "\t" + name;
        env->SetObjectArrayElement(result, i++, env->NewStringUTF(line.c_str()));
    }
    return result;
}

JNIEXPORT jboolean JNICALL Java_org_roma_desktop_radio_WinBle_paired(JNIEnv*, jobject, jlong address) {
    apartment();
    try {
        auto device = BluetoothLEDevice::FromBluetoothAddressAsync(static_cast<uint64_t>(address)).get();
        return device && device.DeviceInformation().Pairing().IsPaired();
    } catch (hresult_error const& e) { lastError = narrow(e.message()); return false; }
}

/** Pairs with the PIN shown on the radio (or the fixed PIN set in its Bluetooth config). Returns DevicePairingResultStatus. */
JNIEXPORT jint JNICALL Java_org_roma_desktop_radio_WinBle_pair(JNIEnv* env, jobject, jlong address, jstring pin) {
    apartment();
    const char* chars = env->GetStringUTFChars(pin, nullptr);
    hstring code = to_hstring(std::string(chars ? chars : ""));
    if (chars) env->ReleaseStringUTFChars(pin, chars);
    try {
        auto device = BluetoothLEDevice::FromBluetoothAddressAsync(static_cast<uint64_t>(address)).get();
        if (!device) { lastError = "Rádio não encontrado."; return -1; }
        auto custom = device.DeviceInformation().Pairing().Custom();
        auto token = custom.PairingRequested([code](auto const&, DevicePairingRequestedEventArgs const& args) {
            if (args.PairingKind() == DevicePairingKinds::ProvidePin) args.Accept(code); else args.Accept();
        });
        auto result = custom.PairAsync(DevicePairingKinds::ProvidePin | DevicePairingKinds::ConfirmOnly,
                                       DevicePairingProtectionLevel::Encryption).get();
        custom.PairingRequested(token);
        return static_cast<jint>(result.Status());
    } catch (hresult_error const& e) { lastError = narrow(e.message()); return -1; }
}

JNIEXPORT jlong JNICALL Java_org_roma_desktop_radio_WinBle_connect(JNIEnv*, jobject, jlong address) {
    apartment();
    auto result = new Radio();
    try {
        result->device = BluetoothLEDevice::FromBluetoothAddressAsync(static_cast<uint64_t>(address)).get();
        if (!result->device) { lastError = "Rádio não encontrado. Ligue o Bluetooth do rádio e busque de novo."; delete result; return 0; }
        auto services = result->device.GetGattServicesForUuidAsync(SERVICE, BluetoothCacheMode::Uncached).get();
        if (services.Status() != GattCommunicationStatus::Success || services.Services().Size() == 0) {
            lastError = services.Status() == GattCommunicationStatus::AccessDenied ? "Acesso negado. Pareie o rádio com o PIN." : "API Meshtastic não encontrada.";
            result->device.Close(); delete result; return 0;
        }
        result->service = services.Services().GetAt(0);
        auto from = result->service.GetCharacteristicsForUuidAsync(FROM_RADIO, BluetoothCacheMode::Uncached).get();
        auto to = result->service.GetCharacteristicsForUuidAsync(TO_RADIO, BluetoothCacheMode::Uncached).get();
        if (from.Status() != GattCommunicationStatus::Success || to.Status() != GattCommunicationStatus::Success ||
            from.Characteristics().Size() == 0 || to.Characteristics().Size() == 0) {
            lastError = "Características Meshtastic não encontradas.";
            result->service.Close(); result->device.Close(); delete result; return 0;
        }
        result->from = from.Characteristics().GetAt(0);
        result->to = to.Characteristics().GetAt(0);
        return reinterpret_cast<jlong>(result);
    } catch (hresult_error const& e) {
        lastError = narrow(e.message());
        try { if (result->service) result->service.Close(); if (result->device) result->device.Close(); } catch (...) { }
        delete result; return 0;
    }
}

JNIEXPORT jboolean JNICALL Java_org_roma_desktop_radio_WinBle_connected(JNIEnv*, jobject, jlong handle) {
    apartment();
    try { return radio(handle)->device.ConnectionStatus() == BluetoothConnectionStatus::Connected; } catch (...) { return false; }
}

/** Returns GattCommunicationStatus: 0 success, 1 unreachable, 2 protocol error, 3 access denied; -1 on exception. */
JNIEXPORT jint JNICALL Java_org_roma_desktop_radio_WinBle_write(JNIEnv* env, jobject, jlong handle, jbyteArray data) {
    apartment();
    try {
        jsize length = env->GetArrayLength(data);
        std::vector<uint8_t> raw(static_cast<size_t>(length));
        if (length > 0) env->GetByteArrayRegion(data, 0, length, reinterpret_cast<jbyte*>(raw.data()));
        DataWriter writer;
        writer.WriteBytes(raw);
        auto status = radio(handle)->to.WriteValueAsync(writer.DetachBuffer(), GattWriteOption::WriteWithResponse).get();
        return static_cast<jint>(status);
    } catch (hresult_error const& e) { lastError = narrow(e.message()); return -1; }
}

/** One FromRadio packet; an empty array means the radio has nothing queued; null on failure. */
JNIEXPORT jbyteArray JNICALL Java_org_roma_desktop_radio_WinBle_read(JNIEnv* env, jobject, jlong handle) {
    apartment();
    try {
        auto result = radio(handle)->from.ReadValueAsync(BluetoothCacheMode::Uncached).get();
        if (result.Status() != GattCommunicationStatus::Success) { lastError = "Erro na leitura do rádio."; return nullptr; }
        return bytes(env, result.Value());
    } catch (hresult_error const& e) { lastError = narrow(e.message()); return nullptr; }
}

JNIEXPORT void JNICALL Java_org_roma_desktop_radio_WinBle_close(JNIEnv*, jobject, jlong handle) {
    apartment();
    auto value = radio(handle);
    if (!value) return;
    try { if (value->service) value->service.Close(); if (value->device) value->device.Close(); } catch (...) { }
    delete value;
}

}
