#ifndef TRRN_OPUS_CTL_HELPER_H
#define TRRN_OPUS_CTL_HELPER_H

#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

/**
 * Configures a libopus OpusEncoder pointer for low-latency wideband VoIP speech.
 * Wraps the variadic C opus_encoder_ctl() function so Swift can call it safely
 * across ARM64 and x86_64 Apple toolchains.
 *
 * Returns 0 (OPUS_OK) when all settings apply cleanly, or the last non-zero Opus error code.
 */
int trrn_opus_configure_voice_encoder(
    void *encoder_state,
    int32_t bitrate_bps,
    int32_t complexity,
    int32_t packet_loss_perc,
    int32_t enable_inband_fec
);

#ifdef __cplusplus
}
#endif

#endif /* TRRN_OPUS_CTL_HELPER_H */
