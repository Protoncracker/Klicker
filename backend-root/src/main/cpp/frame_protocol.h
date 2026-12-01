#ifndef KLICKER_FRAME_PROTOCOL_H
#define KLICKER_FRAME_PROTOCOL_H

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

#define KLICKER_FRAME_HEADER_SIZE 6u
#define KLICKER_FRAME_TRAILER_SIZE 4u
#define KLICKER_FRAME_OVERHEAD 10u
#define KLICKER_MAX_PAYLOAD 131072u
#define KLICKER_MAX_FRAME_SIZE (KLICKER_FRAME_OVERHEAD + KLICKER_MAX_PAYLOAD)
#define KLICKER_MAX_CONTACTS 4096u

#define KLICKER_CREATE_DEVICE_PAYLOAD_SIZE 10u
/* Contact record layout: u16 slot_id (2) + i32 x (4) + i32 y (4) + i32 end_x (4) + i32 end_y (4) + u8 flags (1) = 19 bytes. */
#define KLICKER_CONTACT_RECORD_SIZE 19u
#define KLICKER_ACK_SIZE 8u

#define KLICKER_OP_CREATE_DEVICE 1u
#define KLICKER_OP_CONTACT_BATCH 2u
#define KLICKER_OP_RELEASE_ALL 3u
#define KLICKER_OP_SHUTDOWN 4u

#define KLICKER_FLAG_DOWN 0x01u
#define KLICKER_FLAG_MOVE 0x02u
#define KLICKER_FLAG_UP 0x04u
#define KLICKER_FLAG_VALID_MASK 0x07u

#define KLICKER_PROTO_OK 0
#define KLICKER_PROTO_ERR_NULL -1
#define KLICKER_PROTO_ERR_TRUNCATED -2
#define KLICKER_PROTO_ERR_OVERSIZE -3
#define KLICKER_PROTO_ERR_BAD_CHECKSUM -4
#define KLICKER_PROTO_ERR_UNKNOWN_OPCODE -5
#define KLICKER_PROTO_ERR_BAD_PAYLOAD -6

typedef struct klicker_frame_header {
    uint32_t payload_len;
    uint16_t opcode;
    uint32_t crc32;
    const uint8_t *payload;
} klicker_frame_header_t;

typedef struct klicker_create_device {
    int32_t width;
    int32_t height;
    uint16_t max_slots;
} klicker_create_device_t;

typedef struct klicker_contact_record {
    uint16_t slot_id;
    int32_t x;
    int32_t y;
    int32_t end_x;
    int32_t end_y;
    uint8_t flags;
} klicker_contact_record_t;

/** Reads an unsigned 16-bit little-endian integer from p (must have >= 2 bytes). */
uint16_t klicker_read_u16_le(const uint8_t *p);

/** Reads an unsigned 32-bit little-endian integer from p (must have >= 4 bytes). */
uint32_t klicker_read_u32_le(const uint8_t *p);

/** Reads a signed 32-bit little-endian integer from p (must have >= 4 bytes). */
int32_t klicker_read_i32_le(const uint8_t *p);

/** Writes an unsigned 32-bit integer in little-endian to out (must have >= 4 bytes). */
void klicker_write_u32_le(uint8_t *out, uint32_t value);

/** Writes a signed 32-bit integer in little-endian to out (must have >= 4 bytes). */
void klicker_write_i32_le(uint8_t *out, int32_t value);

/** Computes IEEE 802.3 CRC-32 over data[0..len). Returns 0 if data is NULL or len == 0. */
uint32_t klicker_crc32(const uint8_t *data, size_t len);

/** Validates frame bounds, payload_len <= KLICKER_MAX_PAYLOAD, CRC-32, opcode, and payload rules. */
int klicker_parse_frame(const uint8_t *buf, size_t buf_len, klicker_frame_header_t *out_header);

/** Decodes and validates KLICKER_OP_CREATE_DEVICE payload. */
int klicker_decode_create_device(const uint8_t *payload, uint32_t payload_len, klicker_create_device_t *out_dev);

/** Decodes and validates the contact count and exact byte length of KLICKER_OP_CONTACT_BATCH payload. */
int klicker_decode_contact_batch_count(const uint8_t *payload, uint32_t payload_len, uint16_t *out_count);

/** Decodes and validates a single contact record at index inside KLICKER_OP_CONTACT_BATCH payload. */
int klicker_decode_contact_record(const uint8_t *payload, uint32_t payload_len, uint16_t index, klicker_contact_record_t *out_rec);

#ifdef __cplusplus
}
#endif

#endif /* KLICKER_FRAME_PROTOCOL_H */
