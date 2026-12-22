// SPDX-License-Identifier: GPL-3.0-only
// Host-side interoperability regression tests for the Android Moonlight backend.
#include "Limelight-internal.h"
#include <mbedtls/version.h>
#include <opus_multistream.h>
#include <stdio.h>

CONNECTION_LISTENER_CALLBACKS ListenerCallbacks = {0};

// Keep checks active in Release. This test executable exits on the first error.
#define CHECK(expr) do { \
    if (!(expr)) { \
        fprintf(stderr, "FAIL %s:%d: %s\n", __func__, __LINE__, #expr); \
        exit(EXIT_FAILURE); \
    } \
} while (0)

// Synthetic, fixed test vectors generated with .NET AesGcm and Aes.EncryptCbc.
// The input is one 20 ms Opus silence packet. No recorded traffic is used.
static unsigned char key[16] = {0};
static unsigned char silence[] = {0xf8, 0xff, 0xfe};

static void checkControl(void) {
    // Moonlight stores the 16-byte authentication tag before the ciphertext.
    static const unsigned char expected[] = {
        0x2d, 0xa0, 0xb3, 0x7b, 0xc4, 0xe0, 0xa6, 0x02,
        0x6a, 0xf0, 0xa2, 0xd1, 0x73, 0x46, 0x89, 0xe6,
        0xfb, 0x77, 0x24
    };
    unsigned char iv[12] = {0};
    unsigned char packet[sizeof(expected)], plain[sizeof(silence)];
    int len;
    PPLT_CRYPTO_CONTEXT enc = PltCreateCryptoContext();
    CHECK(enc != NULL);
    CHECK(PltEncryptMessage(enc, ALGORITHM_AES_GCM, 0, key, sizeof(key), iv, sizeof(iv),
                            packet, 16, silence, sizeof(silence), packet + 16, &len));
    CHECK(len == sizeof(silence) && !memcmp(packet, expected, sizeof(expected)));
    PltDestroyCryptoContext(enc);

    PPLT_CRYPTO_CONTEXT dec = PltCreateCryptoContext();
    CHECK(dec != NULL);
    CHECK(PltDecryptMessage(dec, ALGORITHM_AES_GCM, 0, key, sizeof(key), iv, sizeof(iv),
                            packet, 16, packet + 16, len, plain, &len));
    CHECK(len == sizeof(silence) && !memcmp(plain, silence, sizeof(silence)));
    PltDestroyCryptoContext(dec);
    puts("PASS control GCM tag-first framing");
}

static void checkLegacyInput(void) {
    // .NET CBC with no extra padding over two pre-padded 16-byte messages.
    // Each contains the 3 input bytes followed by 13 copies of 0x0d.
    static const unsigned char expected[2][16] = {
        {0x97, 0x52, 0xb5, 0x47, 0xd6, 0x9c, 0x4c, 0xbc,
         0xdf, 0x8b, 0xd9, 0xb2, 0x40, 0x3d, 0xc4, 0x1d},
        {0x8e, 0x00, 0x8d, 0xe0, 0x44, 0x99, 0xc9, 0x98,
         0xc4, 0x36, 0x57, 0xcf, 0xa7, 0xea, 0xd9, 0x25}
    };
    unsigned char iv[16] = {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16};
    PPLT_CRYPTO_CONTEXT enc = PltCreateCryptoContext();
    CHECK(enc != NULL);
    for (int i = 0; i < 2; ++i) {
        unsigned char plain[16], packet[32];
        int len;
        memcpy(plain, silence, sizeof(silence));
        CHECK(PltEncryptMessage(enc, ALGORITHM_AES_CBC, CIPHER_FLAG_PAD_TO_BLOCK_SIZE,
                                key, sizeof(key), iv, sizeof(iv), NULL, 0,
                                plain, sizeof(silence), packet, &len));
        CHECK(len == 16 && !memcmp(packet, expected[i], 16));
    }
    PltDestroyCryptoContext(enc);
    puts("PASS legacy input CBC initial IV and chaining");
}

static void checkAudio(void) {
    // .NET CBC with PKCS#7 padding, as used in the audio stream.
    unsigned char packet[16] = {
        0xe9, 0xa6, 0x08, 0x9a, 0x58, 0x07, 0xa3, 0xe4,
        0x88, 0x5e, 0x9b, 0x10, 0xfb, 0x98, 0xf6, 0x8f
    };
    unsigned char iv[16] = {0}, plain[32];
    int len;
    PPLT_CRYPTO_CONTEXT dec = PltCreateCryptoContext();
    CHECK(dec != NULL);
    CHECK(PltDecryptMessage(dec, ALGORITHM_AES_CBC, CIPHER_FLAG_RESET_IV | CIPHER_FLAG_FINISH,
                            key, sizeof(key), iv, sizeof(iv), NULL, 0,
                            packet, sizeof(packet), plain, &len));
    CHECK(len == sizeof(silence) && !memcmp(plain, silence, sizeof(silence)));
    PltDestroyCryptoContext(dec);
    puts("PASS audio CBC PKCS#7");

    unsigned char map[2] = {0, 1};
    opus_int16 pcm[960 * 2];
    int err;
    OpusMSDecoder *decoder = opus_multistream_decoder_create(48000, 2, 1, 1, map, &err);
    CHECK(decoder != NULL && err == OPUS_OK);
    CHECK(opus_multistream_decode(decoder, plain, len, pcm, 960, 0) == 960);
    opus_multistream_decoder_destroy(decoder);
    puts("PASS multistream Opus stereo at 48 kHz, 960 samples per channel");
}

int main(void) {
    printf("%s, %s\n", MBEDTLS_VERSION_STRING_FULL, opus_get_version_string());
    checkControl();
    checkAudio();
    checkLegacyInput();
    return EXIT_SUCCESS;
}
