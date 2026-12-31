// SPDX-License-Identifier: GPL-3.0-only
/* osnd - FMOD Designer 4.x 의 .fev(FEV1) + FSB4 를 읽어 이벤트를 소리로 내는 작은 부품.
 * C11, 외부 의존은 minimp3.h 하나. 안드로이드 arm64 / 리눅스 / 윈도.
 *
 * 스레드 약속
 *   - 조종 쪽(osnd_load_project, osnd_event_*, osnd_update ...) : 어느 스레드에서 불러도 된다. 안에서 잠금 하나로 줄 세운다.
 *   - 소리 쪽(osnd_mix) : 소리 콜백 스레드 하나에서만. 잠금, 할당, 파일 읽기를 하지 않는다.
 *   - 스트림 채우기(osnd_service) : 파일을 읽는다. 기본은 osnd_update 가 대신 부른다.
 *     cfg.manual_service=1 이면 부르는 쪽이 자기 스레드에서 10~50ms 마다 부른다(로딩 중 음악이 끊기지 않게 하려면 이쪽).
 *
 * 이름은 FMOD Event API 와 하나씩 맞췄다. 결과값 숫자도 FMOD_RESULT(4.28) 와 같아서 게임에 그대로 돌려주면 된다.
 */
#ifndef OSND_H
#define OSND_H
#include <stddef.h>
#include <stdint.h>
#ifdef __cplusplus
extern "C" {
#endif

typedef enum osnd_result {              /* = FMOD_RESULT (4.28) */
    OSND_OK = 0,
    OSND_ERR_FILE_BAD = 19, OSND_ERR_FILE_NOTFOUND = 23, OSND_ERR_FORMAT = 25, OSND_ERR_INTERNAL = 33,
    OSND_ERR_INVALID_HANDLE = 36, OSND_ERR_INVALID_PARAM = 37, OSND_ERR_MEMORY = 44, OSND_ERR_NOTREADY = 56,
    OSND_ERR_VERSION = 84, OSND_ERR_EVENT_FAILED = 85, OSND_ERR_EVENT_INFOONLY = 86, OSND_ERR_EVENT_NAMECONFLICT = 90,
    OSND_ERR_EVENT_NOTFOUND = 91, OSND_ERR_EVENT_ALREADY_LOADED = 94
} osnd_result;

typedef struct osnd_system osnd_system;
/* 손잡이는 전부 32비트 숫자(0 은 없음). 진짜 FMOD 처럼 세대 번호가 들어 있어서, 이미 다른 재생에 넘어간 옛 손잡이로 부르면
 * OSND_ERR_INVALID_HANDLE(36) 이 돌아온다. 32비트 게임 쪽 변수에 그대로 담아 줄 수 있다. */
typedef uint32_t osnd_project;
typedef uint32_t osnd_group;
typedef uint32_t osnd_category;
typedef uint32_t osnd_event;      /* 틀(INFOONLY) 또는 재생 하나 */
typedef uint32_t osnd_param;
typedef uint32_t osnd_bus;        /* 여러 이벤트를 묶어 크기를 한꺼번에 바꾸는 자리 (System::createChannelGroup) */

typedef struct osnd_vec3 { float x, y, z; } osnd_vec3;                /* = FMOD_VECTOR */

/* ---- 파일 ---- */
typedef struct osnd_io {
    void *user;
    /* name: "frpg_main.fev" / "frpg_main.fsb" (경로 없음). 성공 0 을 돌려주고 *handle, *size 를 채운다. */
    int     (*open)(void *user, const char *name, void **handle, uint32_t *size);
    int64_t (*read)(void *user, void *handle, void *dst, uint32_t bytes);         /* 읽은 바이트 수, 실패 음수 */
    int     (*seek)(void *user, void *handle, uint32_t pos);                      /* 성공 0 */
    void    (*close)(void *user, void *handle);
} osnd_io;

typedef struct osnd_config {
    uint32_t  size;              /* sizeof(osnd_config) */
    osnd_io   io;                /* 0 이면 fopen (media_path 아래) */
    int       sample_rate;       /* 0 -> 48000 */
    int       max_voices;        /* 0 -> 64 (동시에 실제로 풀어서 섞는 소리 수. 안 들리는 소리는 자리만 차지하고 위치만 흐른다) */
    int       right_handed;      /* FMOD_INIT_3D_RIGHTHANDED 와 같은 뜻 */
    int       manual_service;    /* 1 -> osnd_update 가 스트림을 채우지 않는다 */
    uint32_t  stream_ring_bytes; /* 0 -> 65536 (압축된 채로 미리 읽어 두는 양, 스트림 하나당) */
    void     *(*alloc)(size_t);  /* 0 -> malloc */
    void      (*dealloc)(void *);
    void      (*log)(const char *msg);
} osnd_config;

/* ---- 시스템 (FMOD::EventSystem / System) ---- */
osnd_result osnd_create(const osnd_config *cfg, osnd_system **out);
osnd_result osnd_release(osnd_system *s);
osnd_result osnd_set_media_path(osnd_system *s, const char *path);            /* fopen 을 쓸 때만 */
osnd_result osnd_update(osnd_system *s);                                      /* 한 프레임에 한 번 */
osnd_result osnd_service(osnd_system *s);                                     /* 스트림 채우기 */
void        osnd_mix(osnd_system *s, float *out_stereo, int frames);          /* 소리 스레드: L,R,L,R... 덮어씀 */
void        osnd_mix_s16(osnd_system *s, int16_t *out_stereo, int frames);
osnd_result osnd_set_listener(osnd_system *s, const osnd_vec3 *pos, const osnd_vec3 *vel, const osnd_vec3 *forward, const osnd_vec3 *up); /* set3DListenerAttributes */
osnd_result osnd_get_listener(osnd_system *s, osnd_vec3 *pos, osnd_vec3 *vel, osnd_vec3 *forward, osnd_vec3 *up);
osnd_result osnd_set_master_volume(osnd_system *s, float v);
osnd_result osnd_set_master_paused(osnd_system *s, int paused);               /* 앱이 뒤로 갔을 때 */
osnd_result osnd_get_num_projects(osnd_system *s, int *n);
osnd_result osnd_get_project_by_index(osnd_system *s, int i, osnd_project *out);
osnd_result osnd_get_project(osnd_system *s, const char *name, osnd_project *out);
osnd_result osnd_get_num_events(osnd_system *s, int *n);

typedef struct osnd_stats { int voices_active, voices_peak, events_playing, streams, instances; uint32_t mem_bytes, bank_bytes; uint32_t stream_starved, voices_failed; float peak; } osnd_stats;  /* peak: 지난번 물어본 뒤 가장 큰 진폭 */
osnd_result osnd_get_stats(osnd_system *s, osnd_stats *st);

/* ---- 프로젝트 (FMOD::EventProject) ---- */
osnd_result osnd_load_project(osnd_system *s, const char *fev_name, osnd_project *out);            /* EventSystem::load */
osnd_result osnd_load_project_memory(osnd_system *s, const void *fev, uint32_t bytes, osnd_project *out); /* loadfrommemory. 안에서 베껴 둔다 */
osnd_result osnd_release_project(osnd_system *s, osnd_project p);                                                   /* EventProject::release */
osnd_result osnd_unload_all(osnd_system *s);                                                         /* EventSystem::unload */
osnd_result osnd_project_get_info(osnd_system *s, osnd_project p, int *index, const char **name);
osnd_result osnd_project_get_num_groups(osnd_system *s, osnd_project p, int *n);
osnd_result osnd_project_get_group_by_index(osnd_system *s, osnd_project p, int i, osnd_group *out);
osnd_result osnd_project_get_group(osnd_system *s, osnd_project p, const char *path, osnd_group *out);              /* "a/b" */
osnd_result osnd_project_get_num_events(osnd_system *s, osnd_project p, int *n);
osnd_result osnd_project_get_event(osnd_system *s, osnd_project p, const char *path, uint32_t mode, osnd_event *out);
osnd_result osnd_project_get_event_by_project_id(osnd_system *s, osnd_project p, uint32_t id, uint32_t mode, osnd_event *out);
osnd_result osnd_project_stop_all(osnd_system *s, osnd_project p, int immediate);

/* fsb 를 미리 메모리로 줄 때. 이름은 확장자 없이. 메모리는 unregister 하거나 시스템을 닫을 때까지 살아 있어야 한다. */
osnd_result osnd_register_bank_memory(osnd_system *s, const char *bank_name, const void *fsb, uint32_t bytes);
/* register 의 반대. 그 뱅크를 쓰던 이벤트를 먼저 끝낸다. 돌아온 뒤에는 메모리를 지워도 된다(소리 스레드가 돌고 있어도, 서 있어도). 등록한 적이 없으면 91. */
osnd_result osnd_unregister_bank_memory(osnd_system *s, const char *bank_name);

/* ---- 그룹 (FMOD::EventGroup) ---- */
osnd_result osnd_group_get_info(osnd_system *s, osnd_group g, int *index, const char **name);
osnd_result osnd_group_get_num_events(osnd_system *s, osnd_group g, int *n);
osnd_result osnd_group_get_num_groups(osnd_system *s, osnd_group g, int *n);
osnd_result osnd_group_get_group_by_index(osnd_system *s, osnd_group g, int i, osnd_group *out);
osnd_result osnd_group_get_group(osnd_system *s, osnd_group g, const char *path, osnd_group *out);
osnd_result osnd_group_get_event_by_index(osnd_system *s, osnd_group g, int i, uint32_t mode, osnd_event *out);
osnd_result osnd_group_get_event(osnd_system *s, osnd_group g, const char *name, uint32_t mode, osnd_event *out);
osnd_result osnd_group_get_parent_group(osnd_system *s, osnd_group g, osnd_group *out);
osnd_result osnd_group_get_parent_project(osnd_system *s, osnd_group g, osnd_project *out);
osnd_result osnd_group_load_event_data(osnd_system *s, osnd_group g);                          /* 이 그룹이 쓰는 fsb 를 미리 읽는다 */
osnd_result osnd_group_free_event_data(osnd_system *s, osnd_group g);

/* ---- 카테고리 (FMOD::EventCategory) ---- */
osnd_result osnd_get_category(osnd_system *s, const char *name, osnd_category *out);   /* "master" 는 뿌리 */
osnd_result osnd_get_category_by_index(osnd_system *s, int i, osnd_category *out);
osnd_result osnd_get_num_categories(osnd_system *s, int *n);
osnd_result osnd_category_get_info(osnd_system *s, osnd_category c, int *index, const char **name);
osnd_result osnd_category_set_volume(osnd_system *s, osnd_category c, float v);
osnd_result osnd_category_get_volume(osnd_system *s, osnd_category c, float *v);
osnd_result osnd_category_set_pitch(osnd_system *s, osnd_category c, float raw);
osnd_result osnd_category_set_paused(osnd_system *s, osnd_category c, int paused);
osnd_result osnd_category_get_paused(osnd_system *s, osnd_category c, int *paused);
osnd_result osnd_category_set_mute(osnd_system *s, osnd_category c, int mute);
osnd_result osnd_category_stop_all(osnd_system *s, osnd_category c);
osnd_result osnd_category_get_num_events(osnd_system *s, osnd_category c, int *n);
osnd_result osnd_category_get_num_categories(osnd_system *s, osnd_category c, int *n);
osnd_result osnd_category_get_category_by_index(osnd_system *s, osnd_category c, int i, osnd_category *out);

/* ---- 이벤트 (FMOD::Event) ---- */
enum { OSND_EVENT_DEFAULT = 0, OSND_EVENT_NONBLOCKING = 1, OSND_EVENT_ERROR_ON_DISKACCESS = 2, OSND_EVENT_INFOONLY = 4 }; /* = FMOD_EVENT_MODE */
enum { OSND_STATE_READY = 1, OSND_STATE_LOADING = 2, OSND_STATE_ERROR = 4, OSND_STATE_PLAYING = 8, OSND_STATE_CHANNELSACTIVE = 16, OSND_STATE_INFOONLY = 32, OSND_STATE_STARVING = 64 }; /* = FMOD_EVENT_STATE */
enum { OSND_PITCH_RAW = 0, OSND_PITCH_OCTAVES, OSND_PITCH_SEMITONES, OSND_PITCH_TONES };    /* = FMOD_EVENT_PITCHUNITS */
typedef enum osnd_cbtype { OSND_CB_SOUNDDEF_START = 1, OSND_CB_SOUNDDEF_END = 2, OSND_CB_STOLEN = 3, OSND_CB_EVENTFINISHED = 4, OSND_CB_EVENTSTARTED = 9 } osnd_cbtype; /* = FMOD_EVENT_CALLBACKTYPE */
typedef osnd_result (*osnd_callback)(osnd_system *s, osnd_event e, osnd_cbtype type, void *p1, void *p2, void *user);  /* 조종 쪽 스레드에서 불린다 */

osnd_result osnd_get_event(osnd_system *s, const char *path, uint32_t mode, osnd_event *out);                   /* "프로젝트/그룹/이벤트" */
osnd_result osnd_event_get(osnd_system *s, uint32_t system_id, uint32_t mode, osnd_event *out);                 /* getEventBySystemID */
osnd_result osnd_get_event_by_guid(osnd_system *s, const uint8_t guid[16], uint32_t mode, osnd_event *out);
osnd_result osnd_find_event(osnd_system *s, const char *name, uint32_t mode, osnd_event *out);                   /* 덧붙인 것: 그룹 없이 이름만으로 찾기 */

typedef struct osnd_event_info { int position_ms, length_ms, channels_playing, instances_active; uint32_t project_id, system_id; float audibility; uint8_t guid[16]; } osnd_event_info;
osnd_result osnd_event_start(osnd_system *s, osnd_event e);
osnd_result osnd_event_stop(osnd_system *s, osnd_event e, int immediate);
osnd_result osnd_event_release(osnd_system *s, osnd_event e);
osnd_result osnd_event_get_info(osnd_system *s, osnd_event e, int *index, const char **name, osnd_event_info *info);
osnd_result osnd_event_get_state(osnd_system *s, osnd_event e, uint32_t *state);
typedef struct osnd_bank_info { char name[256]; int type; } osnd_bank_info;                        /* type 0 스트림, 1 메모리, 2 메모리에 풀어서 */
osnd_result osnd_event_get_banks(osnd_system *s, osnd_event e, osnd_bank_info *out, int max, int *n); /* 이벤트가 쓰는 fsb 목록. *n 은 전체 개수(max 보다 클 수 있다) */
osnd_result osnd_event_get_parent_group(osnd_system *s, osnd_event e, osnd_group *out);
osnd_result osnd_event_get_category(osnd_system *s, osnd_event e, osnd_category *out);
osnd_result osnd_event_set_callback(osnd_system *s, osnd_event e, osnd_callback cb, void *user);
osnd_result osnd_event_set_volume(osnd_system *s, osnd_event e, float v);
osnd_result osnd_event_get_volume(osnd_system *s, osnd_event e, float *v);
osnd_result osnd_event_set_pitch(osnd_system *s, osnd_event e, float v, int units);
osnd_result osnd_event_get_pitch(osnd_system *s, osnd_event e, float *v, int units);
osnd_result osnd_event_set_paused(osnd_system *s, osnd_event e, int paused);
osnd_result osnd_event_get_paused(osnd_system *s, osnd_event e, int *paused);
osnd_result osnd_event_set_mute(osnd_system *s, osnd_event e, int mute);
osnd_result osnd_event_get_mute(osnd_system *s, osnd_event e, int *mute);
osnd_result osnd_event_set_3d_attributes(osnd_system *s, osnd_event e, const osnd_vec3 *pos, const osnd_vec3 *vel, const osnd_vec3 *orient);
osnd_result osnd_event_get_3d_attributes(osnd_system *s, osnd_event e, osnd_vec3 *pos, osnd_vec3 *vel, osnd_vec3 *orient);
osnd_result osnd_event_set_user_data(osnd_system *s, osnd_event e, void *u);
osnd_result osnd_event_get_user_data(osnd_system *s, osnd_event e, void **u);

/* 속성 번호는 FMOD_EVENT_PROPERTY(4.28) 그대로. 48 부터는 사용자 속성(playDistance, stopDistance, returnType, mixerNum ...). */
enum {
    OSND_PROP_NAME = 0, OSND_PROP_VOLUME = 1, OSND_PROP_VOLUME_RANDOM = 2, OSND_PROP_PITCH = 3, OSND_PROP_PITCH_OCTAVES = 4, OSND_PROP_PITCH_SEMITONES = 5, OSND_PROP_PITCH_TONES = 6,
    OSND_PROP_PITCH_RANDOM = 7, OSND_PROP_PITCH_RANDOM_OCTAVES = 8, OSND_PROP_PITCH_RANDOM_SEMITONES = 9, OSND_PROP_PITCH_RANDOM_TONES = 10,
    OSND_PROP_PRIORITY = 11, OSND_PROP_MAX_PLAYBACKS = 12, OSND_PROP_MAX_PLAYBACKS_BEHAVIOR = 13, OSND_PROP_MODE = 14, OSND_PROP_3D_IGNORE_GEOMETRY = 15, OSND_PROP_3D_ROLLOFF = 16,
    OSND_PROP_3D_MIN = 17, OSND_PROP_3D_MAX = 18, OSND_PROP_3D_POSITION = 19, OSND_PROP_CONE_IN = 20, OSND_PROP_CONE_OUT = 21, OSND_PROP_CONE_OUTVOL = 22, OSND_PROP_DOPPLER = 23, OSND_PROP_SPREAD = 24, OSND_PROP_3D_PANLEVEL = 25,
    OSND_PROP_SPK_L = 26, OSND_PROP_SPK_C, OSND_PROP_SPK_R, OSND_PROP_SPK_LS, OSND_PROP_SPK_RS, OSND_PROP_SPK_LR, OSND_PROP_SPK_RR, OSND_PROP_SPK_LFE,
    OSND_PROP_REVERB_WET = 34, OSND_PROP_ONESHOT = 35, OSND_PROP_FADEIN = 36, OSND_PROP_FADEOUT = 37, OSND_PROP_REVERB_DRY = 38, OSND_PROP_TIMEOFFSET = 39, OSND_PROP_SPAWN = 40, OSND_PROP_SPAWN_RANDOM = 41,
    OSND_PROP_WII = 42, OSND_PROP_POS_RANDOM = 43, OSND_PROP_EVENTTYPE = 44, OSND_PROP_STEAL_PRIORITY = 45, OSND_PROP_EFFECTS_AFFECT_REVERB = 46, OSND_PROP_WILL_TERMINATE = 47, OSND_PROP_USER_BASE = 48
};
enum { OSND_PROPTYPE_INT = 0, OSND_PROPTYPE_FLOAT = 1, OSND_PROPTYPE_STRING = 2 };
osnd_result osnd_event_get_num_properties(osnd_system *s, osnd_event e, int *n);
osnd_result osnd_event_get_property_by_index(osnd_system *s, osnd_event e, int prop, void *value, int this_instance);
osnd_result osnd_event_set_property_by_index(osnd_system *s, osnd_event e, int prop, const void *value, int this_instance);
/* 이름으로 찾는 것은 사용자 속성만. 대소문자를 가리지 않는다. */
osnd_result osnd_event_get_property(osnd_system *s, osnd_event e, const char *name, void *value, int this_instance);
osnd_result osnd_event_set_property(osnd_system *s, osnd_event e, const char *name, const void *value, int this_instance);
osnd_result osnd_event_get_property_info(osnd_system *s, osnd_event e, int *prop, const char **name, int *type);

/* 스피커별 크기를 직접 정한다(Channel::setSpeakerLevels 자리). on=0 이면 원래대로. */
osnd_result osnd_event_override_pan(osnd_system *s, osnd_event e, int on, float left, float right);

/* 이벤트의 채널 그룹 크기(Event::getChannelGroup -> ChannelGroup::setVolume). 이벤트 볼륨과 따로 곱해진다. */
osnd_result osnd_event_set_group_volume(osnd_system *s, osnd_event e, float v);
osnd_result osnd_event_get_group_volume(osnd_system *s, osnd_event e, float *v);

/* ---- 묶음 (System::createChannelGroup / ChannelGroup::addGroup, setVolume) ---- */
osnd_result osnd_bus_create(osnd_system *s, const char *name, osnd_bus *out);
osnd_result osnd_bus_release(osnd_system *s, osnd_bus b);
osnd_result osnd_bus_set_volume(osnd_system *s, osnd_bus b, float v);
osnd_result osnd_bus_get_volume(osnd_system *s, osnd_bus b, float *v);
osnd_result osnd_bus_set_parent(osnd_system *s, osnd_bus b, osnd_bus parent);                    /* parent 0 = 맨 위 */
osnd_result osnd_event_set_bus(osnd_system *s, osnd_event e, osnd_bus b);                        /* 0 = 묶음 없음 */

/* ---- 울림 ---- 
 * 이벤트마다 울림으로 보낼 양을 정한다(기본 0). 울림의 성질은 울림 이펙트가 달린 이벤트(frpg_mixer 의 frpg_rev)를 start 하고
 * 매개변수 sd_reverb_size(0~4)를 바꾸면 fev 안의 곡선에서 저절로 정해진다. 진짜 FMOD 의 SFX Reverb 와 같은 식은 아니고 비슷하게 만든 것이다. */
osnd_result osnd_event_set_reverb_send(osnd_system *s, osnd_event e, float level);
osnd_result osnd_set_reverb_volume(osnd_system *s, float v);                                     /* 울림 전체 크기, 기본 1 */

/* ---- 매개변수 (FMOD::EventParameter) ---- */
osnd_result osnd_event_get_num_parameters(osnd_system *s, osnd_event e, int *n);
osnd_result osnd_event_get_parameter_by_index(osnd_system *s, osnd_event e, int i, osnd_param *out);
osnd_result osnd_event_get_parameter(osnd_system *s, osnd_event e, const char *name, osnd_param *out);
osnd_result osnd_param_get_info(osnd_system *s, osnd_param p, int *index, const char **name);
osnd_result osnd_param_get_range(osnd_system *s, osnd_param p, float *lo, float *hi);
osnd_result osnd_param_set_value(osnd_system *s, osnd_param p, float v);
osnd_result osnd_param_get_value(osnd_system *s, osnd_param p, float *v);

#ifdef __cplusplus
}
#endif
#endif
