// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

#include "ds1_runtime.hpp"

#include <cstdio>

namespace ds1 {

namespace {

// FMOD Ex / FMOD Event System HLE (Fase M0/M1: objetos guest validos retornando FMOD_OK = 0)
// Nota: Todos os metodos FMOD C++ exportados com `@@QAG` sao `__stdcall` com `this` como arg0 na pilha!
uint32_t g_fmod_dummy_obj = 0;
uint32_t g_fmod_eventsys_obj = 0;
uint32_t g_fmod_system_obj = 0;
uint32_t g_fmod_project_obj = 0;

void fmod_project_vtable_stub(X86Context& ctx, uint8_t* base, uint32_t method_id) {
    // FMOD::EventProject vtable (FMOD Ex 4.x, __stdcall com this em arg0):
    // 0: release(1), 1: getInfo(3: this, index*, name**), 2: getGroup(4), 3: getGroupByIndex(4),
    // 4: getNumGroups(2), 5: getEvent(4), 6: getEventByProjectID(4), 7: getNumEvents(2), ...
    static const uint8_t kProjArgs[24] = {
        1,3,4,4,2, 4,4,2,4,2, 2,2,2,2,2, 2,2,2,2,2, 2,2,2,2
    };
    uint32_t nargs = (method_id < 24) ? kProjArgs[method_id] : 1;
    if (method_id == 0) { ret_stdcall(ctx, 1, 0); return; }
    if (method_id == 4 || method_id == 7) { // getNumGroups / getNumEvents -> 0
        if (uint32_t out = arg(ctx, base, 1)) wr32(base, out, 0);
        ret_stdcall(ctx, 2, 0);
        return;
    }
    // Demais metodos de EventProject retornam FMOD_ERR_EVENT_NOTFOUND (72) com stack limpa
    ret_stdcall(ctx, nargs, 72);
}

void fmod_vtable_stub(X86Context& ctx, uint8_t* base, uint32_t method_id) {
    // FMOD::EventSystem vtable (FMOD Ex 4.38, __stdcall com `this` em arg0):
    // 0: init(5), 1: release(1), 2: update(1), 3: setMediaPath(2), 4: setPluginPath(2),
    // 5: getVersion(2), 6: getInfo(2), 7: getSystemObject(2), 8: getMusicSystem(2),
    // 9: load(4: this, name_or_data, loadinfo, project**), 10: unload(1), ...
    static const uint8_t kFmodArgs[48] = {
        5,1,1,2,2, 2,2,2,2,4, 1,3,3,2,3, 3,2,2,4,4,
        4,4,4,2,2, 2,2,2,2,2, 2,2,2,2,6, 6,2,2,2,2,
        2,2,2,2,2, 2,2,2
    };
    static int log_cnt = 0;
    if (log_cnt < 25) {
        DS1_DLOG("[DS1-FMOD-VT] #%d slot=%u EIP=0x%08X\n", ++log_cnt, method_id, ctx.eip_atual);
    }
    uint32_t nargs = (method_id < 48) ? kFmodArgs[method_id] : 1;
    if (method_id == 7 || method_id == 8) { // getSystemObject / getMusicSystem
        if (uint32_t out = arg(ctx, base, 1)) wr32(base, out, g_fmod_system_obj);
    } else if (method_id == 9) { // load(this, name, loadinfo, project**)
        if (uint32_t out = arg(ctx, base, 3)) wr32(base, out, g_fmod_project_obj);
    } else if (method_id == 11 || method_id == 12 || method_id == 14 || method_id == 15) {
        if (uint32_t out = arg(ctx, base, 2)) wr32(base, out, g_fmod_dummy_obj);
    } else if (method_id == 18 || method_id == 19 || method_id == 20 || method_id == 21 || method_id == 22) {
        if (uint32_t out = arg(ctx, base, 3)) wr32(base, out, g_fmod_dummy_obj);
    } else if (method_id == 5 || method_id == 13 || method_id == 17 || method_id == 23) {
        if (uint32_t out = arg(ctx, base, 1)) wr32(base, out, 0);
    }
    ret_stdcall(ctx, nargs, 0);
}

uint32_t ensure_fmod_dummy(uint8_t* base) {
    if (!g_fmod_dummy_obj) {
        uint32_t vt = alloc_com_vtable(base, 128, fmod_vtable_stub, 0);
        uint32_t vt_proj = alloc_com_vtable(base, 32, fmod_project_vtable_stub, 0);
        g_fmod_dummy_obj = alloc_com_object(base, vt, 64);
        g_fmod_eventsys_obj = alloc_com_object(base, vt, 64);
        g_fmod_system_obj = alloc_com_object(base, vt, 64);
        g_fmod_project_obj = alloc_com_object(base, vt_proj, 64);
    }
    return g_fmod_dummy_obj;
}

template <uint32_t NArgs>
void fmod_ok(X86Context& ctx, uint8_t*) {
    ret_stdcall(ctx, NArgs, 0); // FMOD_OK = 0
}

// Helper para metodos FMOD que escrevem um ponteiro de objeto em um argumento out (1-based: 0=this)
template <uint32_t NArgs, uint32_t OutArgIdx>
void fmod_ok_out_obj(X86Context& ctx, uint8_t* base) {
    uint32_t out_ptr = arg(ctx, base, OutArgIdx);
    if (out_ptr) wr32(base, out_ptr, ensure_fmod_dummy(base));
    ret_stdcall(ctx, NArgs, 0);
}

template <uint32_t NArgs, uint32_t OutArgIdx>
void fmod_ok_out_zero(X86Context& ctx, uint8_t* base) {
    uint32_t out_ptr = arg(ctx, base, OutArgIdx);
    if (out_ptr) wr32(base, out_ptr, 0);
    ret_stdcall(ctx, NArgs, 0);
}

void fmod_EventSystem_Create(X86Context& ctx, uint8_t* base) {
    ensure_fmod_dummy(base);
    uint32_t out_ptr = arg(ctx, base, 0);
    if (out_ptr) wr32(base, out_ptr, g_fmod_eventsys_obj);
    DS1_DLOG("[DS1-FMOD] FMOD_EventSystem_Create -> 0x%08X (FMOD_OK)\n", g_fmod_eventsys_obj);
    ret_stdcall(ctx, 1, 0);
}

void fmod_getSoftwareFormat(X86Context& ctx, uint8_t* base) {
    // this, samplerate*, format*, numoutputchannels*, maxinputchannels*, resamplemethod*, bits*
    if (uint32_t p = arg(ctx, base, 1)) wr32(base, p, 48000);
    if (uint32_t p = arg(ctx, base, 2)) wr32(base, p, 2); // FMOD_SOUND_FORMAT_PCM16
    if (uint32_t p = arg(ctx, base, 3)) wr32(base, p, 2);
    if (uint32_t p = arg(ctx, base, 4)) wr32(base, p, 2);
    if (uint32_t p = arg(ctx, base, 5)) wr32(base, p, 1);
    if (uint32_t p = arg(ctx, base, 6)) wr32(base, p, 16);
    ret_stdcall(ctx, 7, 0);
}

void fmod_getDriverCaps(X86Context& ctx, uint8_t* base) {
    // this, id, caps*, controlpaneloutputrate*, speakermode* (ou 6 args)
    if (uint32_t p = arg(ctx, base, 2)) wr32(base, p, 0);
    if (uint32_t p = arg(ctx, base, 3)) wr32(base, p, 48000);
    if (uint32_t p = arg(ctx, base, 4)) wr32(base, p, 48000);
    if (uint32_t p = arg(ctx, base, 5)) wr32(base, p, 2); // FMOD_SPEAKERMODE_STEREO
    ret_stdcall(ctx, 6, 0);
}

void fmod_dsp_getOutput(X86Context& ctx, uint8_t* base) {
    // this, index, output**, outputconnection**
    uint32_t d = ensure_fmod_dummy(base);
    if (uint32_t p = arg(ctx, base, 2)) wr32(base, p, d);
    if (uint32_t p = arg(ctx, base, 3)) wr32(base, p, d);
    ret_stdcall(ctx, 4, 0);
}

void fmod_dsp_getInput(X86Context& ctx, uint8_t* base) {
    uint32_t d = ensure_fmod_dummy(base);
    if (uint32_t p = arg(ctx, base, 2)) wr32(base, p, d);
    if (uint32_t p = arg(ctx, base, 3)) wr32(base, p, d);
    ret_stdcall(ctx, 4, 0);
}

} // namespace

void register_ds1_fmod_apis() {
    auto& rt = dfd::rt::Runtime::instance();

    // fmod_event.dll (24 imports)
    rt.register_api("fmod_event.dll", "_FMOD_EventSystem_Create@4", fmod_EventSystem_Create);
    rt.register_api("fmod_event.dll", "?set3DAttributes@Event@FMOD@@QAG?AW4FMOD_RESULT@@PBUFMOD_VECTOR@@00@Z", fmod_ok<4>);
    rt.register_api("fmod_event.dll", "?getInfo@EventParameter@FMOD@@QAG?AW4FMOD_RESULT@@PAHPAPAD@Z", fmod_ok_out_zero<3, 1>);
    rt.register_api("fmod_event.dll", "?getParameterByIndex@Event@FMOD@@QAG?AW4FMOD_RESULT@@HPAPAVEventParameter@2@@Z", fmod_ok_out_obj<3, 2>);
    rt.register_api("fmod_event.dll", "?getNumParameters@Event@FMOD@@QAG?AW4FMOD_RESULT@@PAH@Z", fmod_ok_out_zero<2, 1>);
    rt.register_api("fmod_event.dll", "?setCallback@Event@FMOD@@QAG?AW4FMOD_RESULT@@P6G?AW43@PAUFMOD_EVENT@@W4FMOD_EVENT_CALLBACKTYPE@@PAX22@Z2@Z", fmod_ok<3>);
    rt.register_api("fmod_event.dll", "?getCategory@Event@FMOD@@QAG?AW4FMOD_RESULT@@PAPAVEventCategory@2@@Z", fmod_ok_out_obj<2, 1>);
    rt.register_api("fmod_event.dll", "?getPropertyByIndex@Event@FMOD@@QAG?AW4FMOD_RESULT@@HPAX_N@Z", fmod_ok<4>);
    rt.register_api("fmod_event.dll", "?getProperty@Event@FMOD@@QAG?AW4FMOD_RESULT@@PBDPAX_N@Z", fmod_ok<4>);
    rt.register_api("fmod_event.dll", "?getChannelGroup@Event@FMOD@@QAG?AW4FMOD_RESULT@@PAPAVChannelGroup@2@@Z", fmod_ok_out_obj<2, 1>);
    rt.register_api("fmod_event.dll", "?setVolume@Event@FMOD@@QAG?AW4FMOD_RESULT@@M@Z", fmod_ok<2>);
    rt.register_api("fmod_event.dll", "?setPropertyByIndex@Event@FMOD@@QAG?AW4FMOD_RESULT@@HPAX_N@Z", fmod_ok<4>);
    rt.register_api("fmod_event.dll", "?setPitch@Event@FMOD@@QAG?AW4FMOD_RESULT@@MW4FMOD_EVENT_PITCHUNITS@@@Z", fmod_ok<3>);
    rt.register_api("fmod_event.dll", "?getParameter@Event@FMOD@@QAG?AW4FMOD_RESULT@@PBDPAPAVEventParameter@2@@Z", fmod_ok_out_obj<3, 2>);
    rt.register_api("fmod_event.dll", "?setValue@EventParameter@FMOD@@QAG?AW4FMOD_RESULT@@M@Z", fmod_ok<2>);
    rt.register_api("fmod_event.dll", "?getValue@EventParameter@FMOD@@QAG?AW4FMOD_RESULT@@PAM@Z", fmod_ok_out_zero<2, 1>);
    rt.register_api("fmod_event.dll", "?getInfo@Event@FMOD@@QAG?AW4FMOD_RESULT@@PAHPAPADPAUFMOD_EVENT_INFO@@@Z", fmod_ok_out_zero<4, 1>);
    rt.register_api("fmod_event.dll", "?start@Event@FMOD@@QAG?AW4FMOD_RESULT@@XZ", fmod_ok<1>);
    rt.register_api("fmod_event.dll", "?getPaused@Event@FMOD@@QAG?AW4FMOD_RESULT@@PA_N@Z", fmod_ok_out_zero<2, 1>);
    rt.register_api("fmod_event.dll", "?stop@Event@FMOD@@QAG?AW4FMOD_RESULT@@_N@Z", fmod_ok<2>);
    rt.register_api("fmod_event.dll", "?setPaused@Event@FMOD@@QAG?AW4FMOD_RESULT@@_N@Z", fmod_ok<2>);
    rt.register_api("fmod_event.dll", "?setMute@Event@FMOD@@QAG?AW4FMOD_RESULT@@_N@Z", fmod_ok<2>);
    rt.register_api("fmod_event.dll", "?getState@Event@FMOD@@QAG?AW4FMOD_RESULT@@PAI@Z", fmod_ok_out_zero<2, 1>);
    rt.register_api("fmod_event.dll", "?getParentGroup@Event@FMOD@@QAG?AW4FMOD_RESULT@@PAPAVEventGroup@2@@Z", fmod_ok_out_obj<2, 1>);

    // fmodex.dll (31 imports)
    rt.register_api("fmodex.dll", "_FMOD_Debug_SetLevel@4", fmod_ok<1>);
    rt.register_api("fmodex.dll", "_FMOD_Memory_Initialize@24", fmod_ok<6>);
    rt.register_api("fmodex.dll", "?getNumChannels@ChannelGroup@FMOD@@QAG?AW4FMOD_RESULT@@PAH@Z", fmod_ok_out_zero<2, 1>);
    rt.register_api("fmodex.dll", "?getChannel@ChannelGroup@FMOD@@QAG?AW4FMOD_RESULT@@HPAPAVChannel@2@@Z", fmod_ok_out_obj<3, 2>);
    rt.register_api("fmodex.dll", "?getSoftwareFormat@System@FMOD@@QAG?AW4FMOD_RESULT@@PAHPAW4FMOD_SOUND_FORMAT@@00PAW4FMOD_DSP_RESAMPLER@@0@Z", fmod_getSoftwareFormat);
    rt.register_api("fmodex.dll", "?setSpeakerLevels@Channel@FMOD@@QAG?AW4FMOD_RESULT@@W4FMOD_SPEAKER@@PAMH@Z", fmod_ok<4>);
    rt.register_api("fmodex.dll", "?release@Sound@FMOD@@QAG?AW4FMOD_RESULT@@XZ", fmod_ok<1>);
    rt.register_api("fmodex.dll", "?getNumGroups@ChannelGroup@FMOD@@QAG?AW4FMOD_RESULT@@PAH@Z", fmod_ok_out_zero<2, 1>);
    rt.register_api("fmodex.dll", "?getInfo@DSP@FMOD@@QAG?AW4FMOD_RESULT@@PADPAIPAH22@Z", fmod_ok<6>);
    rt.register_api("fmodex.dll", "?setLevels@DSPConnection@FMOD@@QAG?AW4FMOD_RESULT@@W4FMOD_SPEAKER@@PAMH@Z", fmod_ok<4>);
    rt.register_api("fmodex.dll", "?createSound@System@FMOD@@QAG?AW4FMOD_RESULT@@PBDIPAUFMOD_CREATESOUNDEXINFO@@PAPAVSound@2@@Z", fmod_ok_out_obj<5, 4>);
    rt.register_api("fmodex.dll", "?setVolume@ChannelGroup@FMOD@@QAG?AW4FMOD_RESULT@@M@Z", fmod_ok<2>);
    rt.register_api("fmodex.dll", "?setFileSystem@System@FMOD@@QAG?AW4FMOD_RESULT@@P6G?AW43@PBDHPAIPAPAX2@ZP6G?AW43@PAX4@ZP6G?AW43@44I14@ZP6G?AW43@4I4@ZH@Z", fmod_ok<6>);
    rt.register_api("fmodex.dll", "?getDSPHead@ChannelGroup@FMOD@@QAG?AW4FMOD_RESULT@@PAPAVDSP@2@@Z", fmod_ok_out_obj<2, 1>);
    rt.register_api("fmodex.dll", "?getOutput@DSP@FMOD@@QAG?AW4FMOD_RESULT@@HPAPAV12@PAPAVDSPConnection@2@@Z", fmod_dsp_getOutput);
    rt.register_api("fmodex.dll", "?setMix@DSPConnection@FMOD@@QAG?AW4FMOD_RESULT@@M@Z", fmod_ok<2>);
    rt.register_api("fmodex.dll", "?addInput@DSP@FMOD@@QAG?AW4FMOD_RESULT@@PAV12@PAPAVDSPConnection@2@@Z", fmod_ok_out_obj<3, 2>);
    rt.register_api("fmodex.dll", "?getNumInputs@DSP@FMOD@@QAG?AW4FMOD_RESULT@@PAH@Z", fmod_ok_out_zero<2, 1>);
    rt.register_api("fmodex.dll", "?getInput@DSP@FMOD@@QAG?AW4FMOD_RESULT@@HPAPAV12@PAPAVDSPConnection@2@@Z", fmod_dsp_getInput);
    rt.register_api("fmodex.dll", "?setAdvancedSettings@System@FMOD@@QAG?AW4FMOD_RESULT@@PAUFMOD_ADVANCEDSETTINGS@@@Z", fmod_ok<2>);
    rt.register_api("fmodex.dll", "?getDriverCaps@System@FMOD@@QAG?AW4FMOD_RESULT@@HPAIPAH1PAW4FMOD_SPEAKERMODE@@@Z", fmod_getDriverCaps);
    rt.register_api("fmodex.dll", "?setDSPBufferSize@System@FMOD@@QAG?AW4FMOD_RESULT@@IH@Z", fmod_ok<3>);
    rt.register_api("fmodex.dll", "?getMasterChannelGroup@System@FMOD@@QAG?AW4FMOD_RESULT@@PAPAVChannelGroup@2@@Z", fmod_ok_out_obj<2, 1>);
    rt.register_api("fmodex.dll", "?createChannelGroup@System@FMOD@@QAG?AW4FMOD_RESULT@@PBDPAPAVChannelGroup@2@@Z", fmod_ok_out_obj<3, 2>);
    rt.register_api("fmodex.dll", "?addGroup@ChannelGroup@FMOD@@QAG?AW4FMOD_RESULT@@PAV12@@Z", fmod_ok<2>);
    rt.register_api("fmodex.dll", "?release@ChannelGroup@FMOD@@QAG?AW4FMOD_RESULT@@XZ", fmod_ok<1>);
    rt.register_api("fmodex.dll", "?getOutputHandle@System@FMOD@@QAG?AW4FMOD_RESULT@@PAPAX@Z", fmod_ok_out_zero<2, 1>);
    rt.register_api("fmodex.dll", "?setSpeakerMode@System@FMOD@@QAG?AW4FMOD_RESULT@@W4FMOD_SPEAKERMODE@@@Z", fmod_ok<2>);
    rt.register_api("fmodex.dll", "?disconnectAll@DSP@FMOD@@QAG?AW4FMOD_RESULT@@_N0@Z", fmod_ok<3>);
    rt.register_api("fmodex.dll", "?disconnectFrom@DSP@FMOD@@QAG?AW4FMOD_RESULT@@PAV12@@Z", fmod_ok<2>);
    rt.register_api("fmodex.dll", "?setStreamBufferSize@System@FMOD@@QAG?AW4FMOD_RESULT@@II@Z", fmod_ok<3>);
}

} // namespace ds1
