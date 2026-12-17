# Desktop build of Roma's audio core. scripts/prepare.py places the shared C++ modem in roma/
# and the Android overlay's AudioJni.cpp beside this file, so all platforms compile the same sources.
cmake_minimum_required(VERSION 3.22)
project(roma_audio LANGUAGES CXX)
find_package(JNI REQUIRED)
add_library(roma_audio SHARED AudioJni.cpp roma/RomaAudio.cpp)
target_include_directories(roma_audio PRIVATE ${JNI_INCLUDE_DIRS})
target_compile_features(roma_audio PRIVATE cxx_std_17)
if(MSVC)
  # clang-cl (see app/build.gradle.kts): MSVC-compatible flags, Clang front end.
  target_compile_definitions(roma_audio PRIVATE _USE_MATH_DEFINES NOMINMAX)
  target_compile_options(roma_audio PRIVATE /O2 /EHsc /utf-8)
  # Ship one self-contained DLL: no Visual C++ redistributable needed on the user's PC.
  set_property(TARGET roma_audio PROPERTY MSVC_RUNTIME_LIBRARY "MultiThreaded")
else()
  target_compile_options(roma_audio PRIVATE -O2)
  set_target_properties(roma_audio PROPERTIES CXX_VISIBILITY_PRESET hidden)
  target_link_options(roma_audio PRIVATE -static-libstdc++ -static-libgcc)
endif()

# Bluetooth LE central for Meshtastic radios, Windows only (Linux uses BlueZ over D-Bus from Kotlin).
if(WIN32)
  add_library(roma_ble SHARED ble/WinBle.cpp)
  target_include_directories(roma_ble PRIVATE ${JNI_INCLUDE_DIRS})
  target_compile_features(roma_ble PRIVATE cxx_std_20)
  target_compile_definitions(roma_ble PRIVATE NOMINMAX WIN32_LEAN_AND_MEAN)
  target_compile_options(roma_ble PRIVATE /O2 /EHsc /utf-8)
  set_property(TARGET roma_ble PROPERTY MSVC_RUNTIME_LIBRARY "MultiThreaded")
  target_link_libraries(roma_ble PRIVATE windowsapp)
endif()
