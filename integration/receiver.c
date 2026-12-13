// SPDX-License-Identifier: GPL-2.0-or-later
// Test-only pipe transport for a separately built receiver. No vehicle interfaces.
#include "iccoa_session.h"
#include <unistd.h>
#include <poll.h>
#include <string.h>

static int rx(void *ctx, uint8_t *buf, size_t n, uint32_t ms) {
    struct pollfd fd = {0, POLLIN, 0};
    if (poll(&fd, 1, ms) <= 0) return 0;
    int got = read(0, buf, n);
    if (got <= 0) _exit(10);
    return got;
}
static int tx(void *ctx, const uint8_t *buf, size_t n, uint32_t ms) {
    if (write(1, buf, n) != n) _exit(11);
    return ICCOA_OK;
}
static bool live(void *ctx) { return true; }
static void stop(void *ctx) {}
static int reset(void *ctx) { return 0; }

int main(int argc, char **argv) {
    if (argc != 3) return 2;
    bool quick = strcmp(argv[1], "RESUME_USB") == 0;
    bool silent = strcmp(argv[2], "NORMAL_AND_MIRROR") == 0;
    iccoa_log_init(NULL, 99, false);
    iccoa_config_t cfg;
    iccoa_config_init_defaults(&cfg);
    strcpy(cfg.persist_dir, ".");
    iccoa_crypto_ctx_t crypto;
    if (iccoa_crypto_init(&crypto, ".") || iccoa_crypto_load_or_create_identity(&crypto, &cfg)) return 4;
    strcpy(cfg.usb_pin, quick ? "UNUSED00" : "TESTONLY");
    iccoa_transport_ops_t ops = {.read_bulk=rx, .write_bulk=tx, .is_connected=live,
                                 .close_session=stop, .reset_device=reset};
    iccoa_transport_t tr = {&ops, &cfg};
    iccoa_session_options_t opts = {.cfg=&cfg, .crypto=&crypto, .disable_bridge_flags=true,
                                    .wfd_disable_audio=silent, .wfd_omit_car_mode=silent};
    iccoa_session_t *session = iccoa_session_create(tr, &opts);
    if (!session) return 5;
    for (int i = 0; i < 400; i++) {
        iccoa_session_poll_once(session, 50);
        iccoa_session_tick(session, iccoa_monotonic_ms());
        iccoa_session_stats_t st = {0};
        iccoa_session_get_stats(session, &st);
        if (st.auth_confirmed && st.was_quick_reconnect != quick) return 7;
        if (st.auth_confirmed && st.rtsp_playing && st.mpegts.rtp_packets > 0 &&
            st.mpegts.pat_parsed && st.mpegts.pmt_parsed && st.mpegts.video_pes_packets &&
            st.negotiated_work_modes == 1 &&
            (silent ? st.mpegts.audio_adts_frames == 0 : st.mpegts.audio_adts_frames >= 4) && !st.mpegts.rtp_bad_packets && !st.mpegts.ts_sync_drops) return 0;
    }
    return 6;
}
