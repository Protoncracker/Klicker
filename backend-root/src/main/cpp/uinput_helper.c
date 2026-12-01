#define _POSIX_C_SOURCE 200809L

#include "frame_protocol.h"

#include <errno.h>
#include <fcntl.h>
#include <linux/input.h>
#include <linux/uinput.h>
#include <signal.h>
#include <stddef.h>
#include <stdint.h>
#include <string.h>
#include <sys/ioctl.h>
#include <unistd.h>

#define KLICKER_HELPER_ERR_DEVICE -7
#define KLICKER_HELPER_ERR_IO -8

#define READ_OK 0
#define READ_EOF 1
#define READ_INTERRUPTED 2
#define READ_ERR -1

static uint8_t g_frame_buf[KLICKER_FRAME_OVERHEAD + KLICKER_MAX_PAYLOAD];
static uint8_t g_slot_open[KLICKER_MAX_CONTACTS];
static int32_t g_tracking_ids[KLICKER_MAX_CONTACTS];
static int32_t g_next_tracking_id = 1;
static uint16_t g_open_count = 0u;
static int32_t g_dev_width = 0;
static int32_t g_dev_height = 0;
static uint16_t g_max_slots = 0u;
static int g_uinput_fd = -1;
static volatile sig_atomic_t g_terminate = 0;

static void handle_signal(int sig) {
    (void)sig;
    g_terminate = 1;
}

static int install_signals(void) {
    struct sigaction sa;
    memset(&sa, 0, sizeof(sa));
    sa.sa_handler = handle_signal;
    if (sigemptyset(&sa.sa_mask) != 0) {
        return -1;
    }
    /* Omit SA_RESTART so blocking stdin reads return EINTR promptly on termination signals. */
    sa.sa_flags = 0;
    if (sigaction(SIGTERM, &sa, NULL) != 0) {
        return -1;
    }
    if (sigaction(SIGINT, &sa, NULL) != 0) {
        return -1;
    }
    if (sigaction(SIGHUP, &sa, NULL) != 0) {
        return -1;
    }

    struct sigaction pipe_sa;
    memset(&pipe_sa, 0, sizeof(pipe_sa));
    pipe_sa.sa_handler = SIG_IGN;
    if (sigemptyset(&pipe_sa.sa_mask) != 0) {
        return -1;
    }
    if (sigaction(SIGPIPE, &pipe_sa, NULL) != 0) {
        return -1;
    }
    return 0;
}

static int write_all(int fd, const uint8_t *buf, size_t len) {
    size_t offset = 0u;
    while (offset < len) {
        ssize_t written = write(fd, buf + offset, len - offset);
        if (written < 0) {
            if (errno == EINTR) {
                continue;
            }
            return -1;
        }
        if (written == 0) {
            return -1;
        }
        offset += (size_t)written;
    }
    return 0;
}

static int read_exact(int fd, uint8_t *buf, size_t len) {
    size_t offset = 0u;
    while (offset < len) {
        if (g_terminate != 0) {
            return READ_INTERRUPTED;
        }
        ssize_t n = read(fd, buf + offset, len - offset);
        if (n < 0) {
            if (errno == EINTR) {
                if (g_terminate != 0) {
                    return READ_INTERRUPTED;
                }
                continue;
            }
            return READ_ERR;
        }
        if (n == 0) {
            return READ_EOF;
        }
        offset += (size_t)n;
    }
    return READ_OK;
}

static int send_ack(int32_t status_code, uint32_t seq) {
    uint8_t ack[KLICKER_ACK_SIZE];
    klicker_write_i32_le(ack, status_code);
    klicker_write_u32_le(ack + 4u, seq);
    return write_all(STDOUT_FILENO, ack, sizeof(ack));
}

static int emit_event(int fd, uint16_t type, uint16_t code, int32_t value) {
    struct input_event ev;
    memset(&ev, 0, sizeof(ev));
    ev.type = type;
    ev.code = code;
    ev.value = value;
    return write_all(fd, (const uint8_t *)&ev, sizeof(ev));
}

static int lift_all_contacts(void) {
    if (g_uinput_fd < 0 || g_open_count == 0) {
        return 0;
    }
    int io_failed = 0;
    for (uint16_t slot = 0u; slot < g_max_slots; ++slot) {
        if (g_slot_open[slot] != 0) {
            if (emit_event(g_uinput_fd, EV_ABS, ABS_MT_SLOT, (int32_t)slot) != 0) {
                io_failed = 1;
            }
            if (emit_event(g_uinput_fd, EV_ABS, ABS_MT_TRACKING_ID, -1) != 0) {
                io_failed = 1;
            }
            g_slot_open[slot] = 0u;
            g_tracking_ids[slot] = 0;
            if (g_open_count > 0) {
                --g_open_count;
            }
        }
    }
    if (emit_event(g_uinput_fd, EV_KEY, BTN_TOUCH, 0) != 0) {
        io_failed = 1;
    }
    if (emit_event(g_uinput_fd, EV_SYN, SYN_REPORT, 0) != 0) {
        io_failed = 1;
    }
    return io_failed ? -1 : 0;
}

static int destroy_uinput_device(void) {
    if (g_uinput_fd < 0) {
        return 0;
    }
    int lift_rc = lift_all_contacts();
    int destroy_rc = ioctl(g_uinput_fd, UI_DEV_DESTROY);
    int close_rc = close(g_uinput_fd);
    g_uinput_fd = -1;
    g_max_slots = 0u;
    g_dev_width = 0;
    g_dev_height = 0;
    g_open_count = 0u;
    memset(g_slot_open, 0, sizeof(g_slot_open));
    memset(g_tracking_ids, 0, sizeof(g_tracking_ids));
    return (lift_rc == 0 && destroy_rc >= 0 && close_rc == 0) ? 0 : -1;
}

static int open_uinput_node(void) {
    int fd = open("/dev/uinput", O_WRONLY);
    if (fd < 0 && errno == ENOENT) {
        fd = open("/dev/input/uinput", O_WRONLY);
    }
    return fd;
}

static int create_uinput_device(int32_t width, int32_t height, uint16_t max_slots) {
    if (g_uinput_fd >= 0) {
        return KLICKER_PROTO_ERR_BAD_PAYLOAD;
    }
    int fd = open_uinput_node();
    if (fd < 0) {
        return KLICKER_HELPER_ERR_DEVICE;
    }

    if (ioctl(fd, UI_SET_EVBIT, EV_ABS) < 0 ||
        ioctl(fd, UI_SET_EVBIT, EV_KEY) < 0 ||
        ioctl(fd, UI_SET_EVBIT, EV_SYN) < 0 ||
        ioctl(fd, UI_SET_KEYBIT, BTN_TOUCH) < 0 ||
        ioctl(fd, UI_SET_PROPBIT, INPUT_PROP_DIRECT) < 0 ||
        ioctl(fd, UI_SET_ABSBIT, ABS_MT_SLOT) < 0 ||
        ioctl(fd, UI_SET_ABSBIT, ABS_MT_TRACKING_ID) < 0 ||
        ioctl(fd, UI_SET_ABSBIT, ABS_MT_POSITION_X) < 0 ||
        ioctl(fd, UI_SET_ABSBIT, ABS_MT_POSITION_Y) < 0) {
        (void)close(fd);
        return KLICKER_HELPER_ERR_DEVICE;
    }

    struct uinput_user_dev uidev;
    memset(&uidev, 0, sizeof(uidev));
    memcpy(uidev.name, "klicker-touch", 14u);
    uidev.id.bustype = BUS_VIRTUAL;
    uidev.id.vendor = 0x18D1u;
    uidev.id.product = 0x4B4Cu;
    uidev.id.version = 1u;
    uidev.absmin[ABS_MT_SLOT] = 0;
    uidev.absmax[ABS_MT_SLOT] = (int32_t)(max_slots - 1u);
    uidev.absmin[ABS_MT_TRACKING_ID] = 0;
    uidev.absmax[ABS_MT_TRACKING_ID] = 65535;
    uidev.absmin[ABS_MT_POSITION_X] = 0;
    uidev.absmax[ABS_MT_POSITION_X] = width - 1;
    uidev.absmin[ABS_MT_POSITION_Y] = 0;
    uidev.absmax[ABS_MT_POSITION_Y] = height - 1;

    if (write_all(fd, (const uint8_t *)&uidev, sizeof(uidev)) != 0 ||
        ioctl(fd, UI_DEV_CREATE) < 0) {
        (void)close(fd);
        return KLICKER_HELPER_ERR_DEVICE;
    }

    g_uinput_fd = fd;
    g_dev_width = width;
    g_dev_height = height;
    g_max_slots = max_slots;
    g_open_count = 0u;
    g_next_tracking_id = 1;
    memset(g_slot_open, 0, sizeof(g_slot_open));
    memset(g_tracking_ids, 0, sizeof(g_tracking_ids));
    return KLICKER_PROTO_OK;
}

static int handle_contact_batch(const uint8_t *payload, uint32_t payload_len) {
    if (g_uinput_fd < 0) {
        return KLICKER_PROTO_ERR_BAD_PAYLOAD;
    }
    uint16_t count = 0u;
    int rc = klicker_decode_contact_batch_count(payload, payload_len, &count);
    if (rc != KLICKER_PROTO_OK) {
        return rc;
    }

    /* Validate all records against configured device bounds before emitting any event. */
    for (uint16_t i = 0u; i < count; ++i) {
        klicker_contact_record_t rec;
        rc = klicker_decode_contact_record(payload, payload_len, i, &rec);
        if (rc != KLICKER_PROTO_OK) {
            return rc;
        }
        if (rec.slot_id >= g_max_slots) {
            return KLICKER_PROTO_ERR_BAD_PAYLOAD;
        }
        if (((uint32_t)rec.flags & KLICKER_FLAG_DOWN) != 0u) {
            if (rec.x < 0 || rec.x >= g_dev_width || rec.y < 0 || rec.y >= g_dev_height) {
                return KLICKER_PROTO_ERR_BAD_PAYLOAD;
            }
        }
        if (((uint32_t)rec.flags & KLICKER_FLAG_MOVE) != 0u) {
            if (rec.end_x < 0 || rec.end_x >= g_dev_width || rec.end_y < 0 || rec.end_y >= g_dev_height) {
                return KLICKER_PROTO_ERR_BAD_PAYLOAD;
            }
        }
    }

    if (count == 0) {
        return KLICKER_PROTO_OK;
    }

    /* Phase 1: contact downs. */
    int down_emitted = 0;
    for (uint16_t i = 0u; i < count; ++i) {
        klicker_contact_record_t rec;
        (void)klicker_decode_contact_record(payload, payload_len, i, &rec);
        if (((uint32_t)rec.flags & KLICKER_FLAG_DOWN) != 0u) {
            if (emit_event(g_uinput_fd, EV_ABS, ABS_MT_SLOT, (int32_t)rec.slot_id) != 0) {
                (void)lift_all_contacts();
                return KLICKER_HELPER_ERR_IO;
            }
            if (g_slot_open[rec.slot_id] == 0) {
                int32_t tid = g_next_tracking_id;
                g_next_tracking_id = (g_next_tracking_id >= 65535) ? 1 : (g_next_tracking_id + 1);
                g_slot_open[rec.slot_id] = 1u;
                g_tracking_ids[rec.slot_id] = tid;
                ++g_open_count;
                if (emit_event(g_uinput_fd, EV_ABS, ABS_MT_TRACKING_ID, tid) != 0) {
                    (void)lift_all_contacts();
                    return KLICKER_HELPER_ERR_IO;
                }
                if (g_open_count == 1) {
                    if (emit_event(g_uinput_fd, EV_KEY, BTN_TOUCH, 1) != 0) {
                        (void)lift_all_contacts();
                        return KLICKER_HELPER_ERR_IO;
                    }
                }
            }
            if (emit_event(g_uinput_fd, EV_ABS, ABS_MT_POSITION_X, rec.x) != 0 ||
                emit_event(g_uinput_fd, EV_ABS, ABS_MT_POSITION_Y, rec.y) != 0) {
                (void)lift_all_contacts();
                return KLICKER_HELPER_ERR_IO;
            }
            down_emitted = 1;
        }
    }
    if (down_emitted) {
        if (emit_event(g_uinput_fd, EV_SYN, SYN_REPORT, 0) != 0) {
            (void)lift_all_contacts();
            return KLICKER_HELPER_ERR_IO;
        }
    }

    /* Phase 2: contact moves. */
    int move_emitted = 0;
    for (uint16_t i = 0u; i < count; ++i) {
        klicker_contact_record_t rec;
        (void)klicker_decode_contact_record(payload, payload_len, i, &rec);
        if (((uint32_t)rec.flags & KLICKER_FLAG_MOVE) != 0u && g_slot_open[rec.slot_id] != 0) {
            if (emit_event(g_uinput_fd, EV_ABS, ABS_MT_SLOT, (int32_t)rec.slot_id) != 0 ||
                emit_event(g_uinput_fd, EV_ABS, ABS_MT_POSITION_X, rec.end_x) != 0 ||
                emit_event(g_uinput_fd, EV_ABS, ABS_MT_POSITION_Y, rec.end_y) != 0) {
                (void)lift_all_contacts();
                return KLICKER_HELPER_ERR_IO;
            }
            move_emitted = 1;
        }
    }
    if (move_emitted) {
        if (emit_event(g_uinput_fd, EV_SYN, SYN_REPORT, 0) != 0) {
            (void)lift_all_contacts();
            return KLICKER_HELPER_ERR_IO;
        }
    }

    /* Phase 3: contact ups. */
    int up_emitted = 0;
    for (uint16_t i = 0u; i < count; ++i) {
        klicker_contact_record_t rec;
        (void)klicker_decode_contact_record(payload, payload_len, i, &rec);
        if (((uint32_t)rec.flags & KLICKER_FLAG_UP) != 0u && g_slot_open[rec.slot_id] != 0) {
            if (emit_event(g_uinput_fd, EV_ABS, ABS_MT_SLOT, (int32_t)rec.slot_id) != 0 ||
                emit_event(g_uinput_fd, EV_ABS, ABS_MT_TRACKING_ID, -1) != 0) {
                (void)lift_all_contacts();
                return KLICKER_HELPER_ERR_IO;
            }
            g_slot_open[rec.slot_id] = 0u;
            g_tracking_ids[rec.slot_id] = 0;
            if (g_open_count > 0) {
                --g_open_count;
            }
            if (g_open_count == 0) {
                if (emit_event(g_uinput_fd, EV_KEY, BTN_TOUCH, 0) != 0) {
                    (void)lift_all_contacts();
                    return KLICKER_HELPER_ERR_IO;
                }
            }
            up_emitted = 1;
        }
    }
    if (up_emitted) {
        if (emit_event(g_uinput_fd, EV_SYN, SYN_REPORT, 0) != 0) {
            (void)lift_all_contacts();
            return KLICKER_HELPER_ERR_IO;
        }
    }

    return KLICKER_PROTO_OK;
}

int main(void) {
    if (install_signals() != 0) {
        return 1;
    }

    uint32_t seq = 0u;
    int exit_code = 0;

    while (g_terminate == 0) {
        int hdr_rc = read_exact(STDIN_FILENO, g_frame_buf, KLICKER_FRAME_HEADER_SIZE);
        if (hdr_rc == READ_EOF || hdr_rc == READ_INTERRUPTED) {
            break;
        }
        if (hdr_rc != READ_OK) {
            exit_code = 1;
            break;
        }
        ++seq;

        uint32_t payload_len = klicker_read_u32_le(g_frame_buf);
        if (payload_len > KLICKER_MAX_PAYLOAD) {
            (void)send_ack(KLICKER_PROTO_ERR_OVERSIZE, seq);
            exit_code = 1;
            break;
        }

        size_t rest_len = (size_t)payload_len + KLICKER_FRAME_TRAILER_SIZE;
        int body_rc = read_exact(STDIN_FILENO, g_frame_buf + KLICKER_FRAME_HEADER_SIZE, rest_len);
        if (body_rc == READ_EOF) {
            (void)send_ack(KLICKER_PROTO_ERR_TRUNCATED, seq);
            break;
        }
        if (body_rc == READ_INTERRUPTED) {
            break;
        }
        if (body_rc != READ_OK) {
            exit_code = 1;
            break;
        }

        klicker_frame_header_t hdr;
        int parse_rc = klicker_parse_frame(
            g_frame_buf,
            (size_t)KLICKER_FRAME_HEADER_SIZE + rest_len,
            &hdr
        );
        if (parse_rc != KLICKER_PROTO_OK) {
            if (send_ack(parse_rc, seq) != 0) {
                exit_code = 1;
                break;
            }
            continue;
        }

        if (hdr.opcode == KLICKER_OP_CREATE_DEVICE) {
            klicker_create_device_t dev;
            int rc = klicker_decode_create_device(hdr.payload, hdr.payload_len, &dev);
            if (rc == KLICKER_PROTO_OK) {
                rc = create_uinput_device(dev.width, dev.height, dev.max_slots);
            }
            if (send_ack(rc, seq) != 0 || rc != KLICKER_PROTO_OK) {
                exit_code = 1;
                break;
            }
        } else if (hdr.opcode == KLICKER_OP_CONTACT_BATCH) {
            int rc = handle_contact_batch(hdr.payload, hdr.payload_len);
            if (send_ack(rc, seq) != 0) {
                exit_code = 1;
                break;
            }
            if (rc == KLICKER_HELPER_ERR_IO) {
                exit_code = 1;
                break;
            }
        } else if (hdr.opcode == KLICKER_OP_RELEASE_ALL) {
            int rc = (g_uinput_fd < 0) ? KLICKER_PROTO_ERR_BAD_PAYLOAD
                                       : ((lift_all_contacts() == 0) ? KLICKER_PROTO_OK : KLICKER_HELPER_ERR_IO);
            if (send_ack(rc, seq) != 0 || rc == KLICKER_HELPER_ERR_IO) {
                exit_code = 1;
                break;
            }
        } else if (hdr.opcode == KLICKER_OP_SHUTDOWN) {
            int destroy_rc = destroy_uinput_device();
            int ack_status = (destroy_rc == 0) ? KLICKER_PROTO_OK : KLICKER_HELPER_ERR_IO;
            if (send_ack(ack_status, seq) != 0 || destroy_rc != 0) {
                exit_code = 1;
            }
            return exit_code;
        }
    }

    if (destroy_uinput_device() != 0) {
        exit_code = 1;
    }
    return exit_code;
}
