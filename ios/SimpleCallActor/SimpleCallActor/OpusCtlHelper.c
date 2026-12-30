#include "OpusCtlHelper.h"

#if __has_include(<opus.h>)
#include <opus.h>
#elif __has_include(<opus/opus.h>)
#include <opus/opus.h>
#else
/* RFC 6716 / libopus frozen ABI declarations for SwiftPM module-scoped headers */
extern int opus_encoder_ctl(void *st, int request, ...);

enum {
    OPUS_OK = 0,
    OPUS_SET_BITRATE_REQUEST = 4002,
    OPUS_SET_COMPLEXITY_REQUEST = 4010,
    OPUS_SET_INBAND_FEC_REQUEST = 4012,
    OPUS_SET_PACKET_LOSS_PERC_REQUEST = 4014,
    OPUS_SET_DTX_REQUEST = 4016,
    OPUS_SET_SIGNAL_REQUEST = 4024,
    OPUS_SIGNAL_VOICE = 3001
};
#endif

int trrn_opus_configure_voice_encoder(
    void *encoder_state,
    int32_t bitrate_bps,
    int32_t complexity,
    int32_t packet_loss_perc,
    int32_t enable_inband_fec
) {
    if (!encoder_state) {
        return -1;
    }

    /* Always cast variadic integer arguments explicitly to int32_t (opus_int32)
       for Apple ARM64 Darwin variadic stack-argument ABI safety. */
    int32_t clamped_bitrate = bitrate_bps;
    if (clamped_bitrate < 6000) clamped_bitrate = 6000;
    if (clamped_bitrate > 48000) clamped_bitrate = 48000;

    int32_t clamped_complexity = complexity;
    if (clamped_complexity < 0) clamped_complexity = 0;
    if (clamped_complexity > 10) clamped_complexity = 10;

    int32_t clamped_loss = packet_loss_perc;
    if (clamped_loss < 0) clamped_loss = 0;
    if (clamped_loss > 100) clamped_loss = 100;

    int32_t fec_flag = enable_inband_fec ? 1 : 0;
    int first_err = 0;
    int err = 0;

    err = opus_encoder_ctl(encoder_state, OPUS_SET_BITRATE_REQUEST, clamped_bitrate);
    if (err != 0 && first_err == 0) first_err = err;

    err = opus_encoder_ctl(encoder_state, OPUS_SET_COMPLEXITY_REQUEST, clamped_complexity);
    if (err != 0 && first_err == 0) first_err = err;

    err = opus_encoder_ctl(encoder_state, OPUS_SET_SIGNAL_REQUEST, (int32_t)OPUS_SIGNAL_VOICE);
    if (err != 0 && first_err == 0) first_err = err;

    err = opus_encoder_ctl(encoder_state, OPUS_SET_INBAND_FEC_REQUEST, fec_flag);
    if (err != 0 && first_err == 0) first_err = err;

    err = opus_encoder_ctl(encoder_state, OPUS_SET_PACKET_LOSS_PERC_REQUEST, clamped_loss);
    if (err != 0 && first_err == 0) first_err = err;

    /* Keep DTX disabled so pauses between words never trigger sudden comfort-noise steps. */
    err = opus_encoder_ctl(encoder_state, OPUS_SET_DTX_REQUEST, (int32_t)0);
    if (err != 0 && first_err == 0) first_err = err;

    return first_err;
}
