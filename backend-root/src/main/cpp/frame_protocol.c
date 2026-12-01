#include "frame_protocol.h"

#include <string.h>

uint16_t klicker_read_u16_le(const uint8_t *p) {
    return (uint16_t)(((uint16_t)p[0]) | ((uint16_t)p[1] << 8u));
}

uint32_t klicker_read_u32_le(const uint8_t *p) {
    return ((uint32_t)p[0]) |
           ((uint32_t)p[1] << 8u) |
           ((uint32_t)p[2] << 16u) |
           ((uint32_t)p[3] << 24u);
}

int32_t klicker_read_i32_le(const uint8_t *p) {
    uint32_t raw = klicker_read_u32_le(p);
    int32_t value = 0;
    memcpy(&value, &raw, sizeof(value));
    return value;
}

void klicker_write_u32_le(uint8_t *out, uint32_t value) {
    out[0] = (uint8_t)(value & 0xFFu);
    out[1] = (uint8_t)((value >> 8u) & 0xFFu);
    out[2] = (uint8_t)((value >> 16u) & 0xFFu);
    out[3] = (uint8_t)((value >> 24u) & 0xFFu);
}

void klicker_write_i32_le(uint8_t *out, int32_t value) {
    uint32_t raw = 0;
    memcpy(&raw, &value, sizeof(raw));
    klicker_write_u32_le(out, raw);
}

uint32_t klicker_crc32(const uint8_t *data, size_t len) {
    if (data == NULL || len == 0u) {
        return 0u;
    }
    uint32_t crc = 0xFFFFFFFFu;
    for (size_t i = 0u; i < len; ++i) {
        crc ^= (uint32_t)data[i];
        for (uint32_t bit = 0u; bit < 8u; ++bit) {
            uint32_t mask = (uint32_t)(-(int32_t)(crc & 1u));
            crc = (crc >> 1u) ^ (0xEDB88320u & mask);
        }
    }
    return ~crc;
}

int klicker_decode_create_device(const uint8_t *payload, uint32_t payload_len, klicker_create_device_t *out_dev) {
    if (payload == NULL || out_dev == NULL) {
        return KLICKER_PROTO_ERR_NULL;
    }
    if (payload_len != KLICKER_CREATE_DEVICE_PAYLOAD_SIZE) {
        return KLICKER_PROTO_ERR_BAD_PAYLOAD;
    }
    int32_t width = klicker_read_i32_le(payload);
    int32_t height = klicker_read_i32_le(payload + 4u);
    uint16_t max_slots = klicker_read_u16_le(payload + 8u);
    if (width <= 0 || height <= 0 || max_slots == 0 || (uint32_t)max_slots > KLICKER_MAX_CONTACTS) {
        return KLICKER_PROTO_ERR_BAD_PAYLOAD;
    }
    out_dev->width = width;
    out_dev->height = height;
    out_dev->max_slots = max_slots;
    return KLICKER_PROTO_OK;
}

int klicker_decode_contact_batch_count(const uint8_t *payload, uint32_t payload_len, uint16_t *out_count) {
    if (payload == NULL || out_count == NULL) {
        return KLICKER_PROTO_ERR_NULL;
    }
    if (payload_len < 2u) {
        return KLICKER_PROTO_ERR_BAD_PAYLOAD;
    }
    uint16_t count = klicker_read_u16_le(payload);
    if ((uint32_t)count > KLICKER_MAX_CONTACTS) {
        return KLICKER_PROTO_ERR_BAD_PAYLOAD;
    }
    uint32_t expected_len = 2u + (uint32_t)count * KLICKER_CONTACT_RECORD_SIZE;
    if (payload_len != expected_len) {
        return KLICKER_PROTO_ERR_BAD_PAYLOAD;
    }
    *out_count = count;
    return KLICKER_PROTO_OK;
}

int klicker_decode_contact_record(const uint8_t *payload, uint32_t payload_len, uint16_t index, klicker_contact_record_t *out_rec) {
    if (payload == NULL || out_rec == NULL) {
        return KLICKER_PROTO_ERR_NULL;
    }
    uint16_t count = 0u;
    int count_rc = klicker_decode_contact_batch_count(payload, payload_len, &count);
    if (count_rc != KLICKER_PROTO_OK) {
        return count_rc;
    }
    if (index >= count) {
        return KLICKER_PROTO_ERR_BAD_PAYLOAD;
    }
    const uint8_t *rec = payload + 2u + (size_t)index * KLICKER_CONTACT_RECORD_SIZE;
    uint16_t slot_id = klicker_read_u16_le(rec);
    int32_t x = klicker_read_i32_le(rec + 2u);
    int32_t y = klicker_read_i32_le(rec + 6u);
    int32_t end_x = klicker_read_i32_le(rec + 10u);
    int32_t end_y = klicker_read_i32_le(rec + 14u);
    uint8_t flags = rec[18u];
    if ((uint32_t)slot_id >= KLICKER_MAX_CONTACTS ||
        ((uint32_t)flags & (~KLICKER_FLAG_VALID_MASK)) != 0u ||
        flags == 0) {
        return KLICKER_PROTO_ERR_BAD_PAYLOAD;
    }
    out_rec->slot_id = slot_id;
    out_rec->x = x;
    out_rec->y = y;
    out_rec->end_x = end_x;
    out_rec->end_y = end_y;
    out_rec->flags = flags;
    return KLICKER_PROTO_OK;
}

int klicker_parse_frame(const uint8_t *buf, size_t buf_len, klicker_frame_header_t *out_header) {
    if (buf == NULL || out_header == NULL) {
        return KLICKER_PROTO_ERR_NULL;
    }
    if (buf_len < KLICKER_FRAME_OVERHEAD) {
        return KLICKER_PROTO_ERR_TRUNCATED;
    }
    uint32_t payload_len = klicker_read_u32_le(buf);
    if (payload_len > KLICKER_MAX_PAYLOAD) {
        return KLICKER_PROTO_ERR_OVERSIZE;
    }
    size_t total_len = (size_t)KLICKER_FRAME_OVERHEAD + (size_t)payload_len;
    if (buf_len < total_len) {
        return KLICKER_PROTO_ERR_TRUNCATED;
    }

    size_t crc_offset = (size_t)KLICKER_FRAME_HEADER_SIZE + (size_t)payload_len;
    uint32_t expected_crc = klicker_read_u32_le(buf + crc_offset);
    uint32_t actual_crc = klicker_crc32(buf, crc_offset);
    if (actual_crc != expected_crc) {
        return KLICKER_PROTO_ERR_BAD_CHECKSUM;
    }

    uint16_t opcode = klicker_read_u16_le(buf + 4u);
    const uint8_t *payload = buf + KLICKER_FRAME_HEADER_SIZE;

    switch (opcode) {
        case KLICKER_OP_CREATE_DEVICE: {
            klicker_create_device_t dev;
            int rc = klicker_decode_create_device(payload, payload_len, &dev);
            if (rc != KLICKER_PROTO_OK) {
                return rc;
            }
            break;
        }
        case KLICKER_OP_CONTACT_BATCH: {
            uint16_t count = 0u;
            int rc = klicker_decode_contact_batch_count(payload, payload_len, &count);
            if (rc != KLICKER_PROTO_OK) {
                return rc;
            }
            for (uint16_t i = 0u; i < count; ++i) {
                klicker_contact_record_t rec;
                int rec_rc = klicker_decode_contact_record(payload, payload_len, i, &rec);
                if (rec_rc != KLICKER_PROTO_OK) {
                    return rec_rc;
                }
            }
            break;
        }
        case KLICKER_OP_RELEASE_ALL:
        case KLICKER_OP_SHUTDOWN:
            if (payload_len != 0u) {
                return KLICKER_PROTO_ERR_BAD_PAYLOAD;
            }
            break;
        default:
            return KLICKER_PROTO_ERR_UNKNOWN_OPCODE;
    }

    out_header->payload_len = payload_len;
    out_header->opcode = opcode;
    out_header->crc32 = actual_crc;
    out_header->payload = payload;
    return KLICKER_PROTO_OK;
}
