# Aktivwort (ab 1.94, HP-085): Mel-Merkmale wie ESPHome micro_wake_word über das TFLM-Mikrofrontend
cmake_minimum_required(VERSION 3.22.1)
project("hapanelvoice")

set(MFE ${CMAKE_CURRENT_SOURCE_DIR}/microfrontend)
add_library(hapanelmel SHARED
    mel_jni.cpp
    ${MFE}/frontend.c ${MFE}/frontend_util.c ${MFE}/window.c ${MFE}/window_util.c
    ${MFE}/fft.cc ${MFE}/fft_util.cc ${MFE}/filterbank.c ${MFE}/filterbank_util.c
    ${MFE}/noise_reduction.c ${MFE}/noise_reduction_util.c ${MFE}/pcan_gain_control.c ${MFE}/pcan_gain_control_util.c
    ${MFE}/log_scale.c ${MFE}/log_scale_util.c ${MFE}/log_lut.c
    ${MFE}/kiss_fft.c ${MFE}/kiss_fftr.c
)
# KISS FFT in 16-Bit-Festkomma (fft.cc nutzt kissfft_fixed16, siehe kiss_fft_int16.h)
target_compile_definitions(hapanelmel PRIVATE FIXED_POINT=16)
target_compile_options(hapanelmel PRIVATE -Wno-unused-function -Wno-unused-variable -Wno-sign-compare)
target_link_libraries(hapanelmel android log)
