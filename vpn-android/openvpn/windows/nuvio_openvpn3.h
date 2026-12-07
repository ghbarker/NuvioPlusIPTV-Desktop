#pragma once

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

#if defined(NUVIO_OVPN3_BUILD)
#define NUVIO_OVPN3_EXPORT __declspec(dllexport)
#else
#define NUVIO_OVPN3_EXPORT
#endif
typedef struct nuvio_ovpn3_session nuvio_ovpn3_session;

enum nuvio_ovpn3_event {
    NUVIO_OVPN3_CONNECTED = 1,
    NUVIO_OVPN3_DOWN = 2,
    NUVIO_OVPN3_AUTH_REJECTED = 3,
    NUVIO_OVPN3_FAILED = 4,
    NUVIO_OVPN3_STOPPED = 5,
};

/* Calls run on the protocol thread. Inputs are valid only during the callback.
 * The owner's packet sink must queue or deliver without blocking. Return zero
 * from configure if its private IP stack is not ready for the new generation. */
typedef struct nuvio_ovpn3_callbacks {
    void *owner;
    int (*configure)(void *owner, const char *const addresses[], size_t address_count,
                     const char *const dns[], size_t dns_count, unsigned mtu);
    int (*packet)(void *owner, const uint8_t *packet, size_t length);
    void (*event)(void *owner, enum nuvio_ovpn3_event event, uint64_t generation);
} nuvio_ovpn3_callbacks;

/* Callers must first validate credentials, inline material and options through
 * the application's ProfileImport policy. No file, OS adapter or routes are
 * configured by this API. Readiness additionally requires a tunneled probe. */
NUVIO_OVPN3_EXPORT int nuvio_ovpn3_eval(const uint8_t *profile, size_t length, int client_cert_optional, int allow_legacy_cbc);
NUVIO_OVPN3_EXPORT nuvio_ovpn3_session *nuvio_ovpn3_create(
    const uint8_t *profile, size_t length, int client_cert_optional, int allow_legacy_cbc,
    const char *username, const char *password, const nuvio_ovpn3_callbacks *callbacks);
/* Blocks on the protocol thread. A session may run only once. */
NUVIO_OVPN3_EXPORT int nuvio_ovpn3_run(nuvio_ovpn3_session *session);
/* Submit a local L3 packet from another thread. False means no active generation
 * or the bounded native queue cannot accept another packet. */
NUVIO_OVPN3_EXPORT int nuvio_ovpn3_send(nuvio_ovpn3_session *session, const uint8_t *packet, size_t length);
NUVIO_OVPN3_EXPORT void nuvio_ovpn3_stop(nuvio_ovpn3_session *session);
/* Owners may destroy only after run has returned and calls have retired. */
NUVIO_OVPN3_EXPORT void nuvio_ovpn3_free(nuvio_ovpn3_session *session);

#ifdef __cplusplus
}
#endif
