// bayer_cap - list V4L2 camera nodes and capture raw (Bayer) frames on Android.
// Build: see build.sh. Needs root on the device for /dev/video* of the camera.
//
// Usage:
//   bayer_cap list
//   bayer_cap cap [options] <node> <WxH> <FOURCC> <out-prefix> [count]
// Options:
//   --mplane          multi-plane capture (EXYNOS IS nodes use this, type 10)
//   --input N         S_INPUT index for the node (for example 17920 = byrp)
//   --bpl N           bytes per line (plane 0)
//   --dmabuf          use DMABUF buffers from /dev/dma_heap instead of MMAP
//   --bufsize N       DMABUF buffer size in bytes
//   --bufs N          REQBUFS count (default 4, DMABUF default 8)
//   --ctrl ID:VAL     VIDIOC_S_CTRL before S_INPUT (repeat, ID may be hex)

#include <errno.h>
#include <fcntl.h>
#include <linux/videodev2.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <sys/types.h>
#include <unistd.h>

#define MAXBUF 64

struct dma_heap_allocation_data {
    uint64_t len;
    uint32_t fd;
    uint32_t fd_flags;
    uint64_t heap_flags;
};
#define DMA_HEAP_IOCTL_ALLOC _IOWR('H', 0x0, struct dma_heap_allocation_data)

static int alloc_dmabuf(size_t len) {
    const char *heaps[] = {
        "/dev/dma_heap/system",
        "/dev/dma_heap/system-uncached",
        "/dev/dma_heap/camera",
    };
    for (unsigned i = 0; i < sizeof(heaps) / sizeof(heaps[0]); i++) {
        int h = open(heaps[i], O_RDWR | O_CLOEXEC);
        if (h < 0) continue;
        struct dma_heap_allocation_data d;
        memset(&d, 0, sizeof(d));
        d.len = len;
        d.fd_flags = O_RDWR | O_CLOEXEC;
        int r = ioctl(h, DMA_HEAP_IOCTL_ALLOC, &d);
        int e = errno;
        close(h);
        if (r == 0) return (int)d.fd;
        fprintf(stderr, "dma_heap %s: %s\n", heaps[i], strerror(e));
    }
    return -1;
}

static void fourcc_str(uint32_t f, char out[5]) {
    out[0] = (char)(f & 0xff);
    out[1] = (char)((f >> 8) & 0xff);
    out[2] = (char)((f >> 16) & 0xff);
    out[3] = (char)((f >> 24) & 0xff);
    out[4] = 0;
}

static uint32_t parse_fourcc(const char *s) {
    if (strlen(s) != 4) {
        fprintf(stderr, "fourcc must be 4 characters, got '%s'\n", s);
        exit(1);
    }
    return (uint32_t)(uint8_t)s[0] | ((uint32_t)(uint8_t)s[1] << 8) |
           ((uint32_t)(uint8_t)s[2] << 16) | ((uint32_t)(uint8_t)s[3] << 24);
}

static int xioctl(int fd, unsigned long req, void *arg, const char *what) {
    int r;
    do {
        r = ioctl(fd, req, arg);
    } while (r == -1 && errno == EINTR);
    if (r == -1) fprintf(stderr, "%s: %s\n", what, strerror(errno));
    return r;
}

static int cmd_list(void) {
    char path[64];
    int found = 0;
    for (int i = 0; i < 256; i++) {
        snprintf(path, sizeof(path), "/dev/video%d", i);
        int fd = open(path, O_RDWR | O_NONBLOCK);
        if (fd < 0) continue;
        struct v4l2_capability cap;
        memset(&cap, 0, sizeof(cap));
        if (xioctl(fd, VIDIOC_QUERYCAP, &cap, path) == 0) {
            char name[64];
            snprintf(name, sizeof(name), "/sys/class/video4linux/video%d/name", i);
            char sysname[128] = "";
            FILE *f = fopen(name, "r");
            if (f) {
                if (fgets(sysname, sizeof(sysname), f)) {
                    char *nl = strchr(sysname, '\n');
                    if (nl) *nl = 0;
                }
                fclose(f);
            }
            printf("/dev/video%d  driver=%s  card=%s  sysfs=%s\n", i,
                   (char *)cap.driver, (char *)cap.card, sysname);
            found = 1;
            int anyfmt = 0;
            for (int t = 0; t < 2; t++) {
                enum v4l2_buf_type type = t == 0 ? V4L2_BUF_TYPE_VIDEO_CAPTURE
                                                 : V4L2_BUF_TYPE_VIDEO_CAPTURE_MPLANE;
                struct v4l2_fmtdesc d;
                memset(&d, 0, sizeof(d));
                d.type = type;
                for (d.index = 0; ioctl(fd, VIDIOC_ENUM_FMT, &d) == 0; d.index++) {
                    anyfmt = 1;
                    char fc[5];
                    fourcc_str(d.pixelformat, fc);
                    printf("    fmt %s  %s%s\n", fc, (char *)d.description,
                           t == 1 ? "  (multi-plane)" : "");
                    struct v4l2_frmsizeenum fs;
                    memset(&fs, 0, sizeof(fs));
                    fs.pixel_format = d.pixelformat;
                    int n = 0;
                    while (ioctl(fd, VIDIOC_ENUM_FRAMESIZES, &fs) == 0 && n < 6) {
                        if (fs.type == V4L2_FRMSIZE_TYPE_DISCRETE)
                            printf("        %ux%u\n", fs.discrete.width, fs.discrete.height);
                        else
                            printf("        step %ux%u\n", fs.stepwise.max_width,
                                   fs.stepwise.max_height);
                        fs.index++;
                        n++;
                    }
                }
            }
            if (!anyfmt) {
                struct v4l2_format gf;
                memset(&gf, 0, sizeof(gf));
                gf.type = V4L2_BUF_TYPE_VIDEO_CAPTURE;
                int r1 = ioctl(fd, VIDIOC_G_FMT, &gf);
                int e1 = errno;
                gf.type = V4L2_BUF_TYPE_VIDEO_CAPTURE_MPLANE;
                int r2 = ioctl(fd, VIDIOC_G_FMT, &gf);
                int e2 = errno;
                printf("    no formats: caps=0x%08x G_FMT single=%d/%s mplane=%d/%s\n",
                       cap.capabilities, r1, strerror(e1), r2, strerror(e2));
                if (r2 == 0) {
                    char fc[5];
                    fourcc_str(gf.fmt.pix_mp.pixelformat, fc);
                    printf("    current: %ux%u fmt=%s planes=%u sizeimage=%u\n",
                           gf.fmt.pix_mp.width, gf.fmt.pix_mp.height, fc,
                           gf.fmt.pix_mp.num_planes, gf.fmt.pix_mp.plane_fmt[0].sizeimage);
                }
            }
        }
        close(fd);
    }
    if (!found) printf("No /dev/video* node opened. Are you root?\n");
    return found ? 0 : 1;
}

struct buf {
    void *start;
    size_t len;
    int fd;
};

static int try_setfmt(int fd, int mplane, unsigned w, unsigned h, uint32_t fourcc,
                      unsigned bpl) {
    struct v4l2_format fmt;
    memset(&fmt, 0, sizeof(fmt));
    if (!mplane) {
        fmt.type = V4L2_BUF_TYPE_VIDEO_CAPTURE;
        fmt.fmt.pix.width = w;
        fmt.fmt.pix.height = h;
        fmt.fmt.pix.pixelformat = fourcc;
        fmt.fmt.pix.field = V4L2_FIELD_NONE;
        fmt.fmt.pix.colorspace = V4L2_COLORSPACE_SRGB;
        if (bpl) fmt.fmt.pix.bytesperline = bpl;
    } else {
        fmt.type = V4L2_BUF_TYPE_VIDEO_CAPTURE_MPLANE;
        fmt.fmt.pix_mp.width = w;
        fmt.fmt.pix_mp.height = h;
        fmt.fmt.pix_mp.pixelformat = fourcc;
        fmt.fmt.pix_mp.field = V4L2_FIELD_NONE;
        fmt.fmt.pix_mp.colorspace = V4L2_COLORSPACE_SRGB;
        fmt.fmt.pix_mp.num_planes = 1;
        if (bpl) fmt.fmt.pix_mp.plane_fmt[0].bytesperline = bpl;
    }
    return ioctl(fd, VIDIOC_S_FMT, &fmt);
}

static int capture_one(int fd, int mplane, unsigned w, unsigned h, uint32_t fourcc,
                       const char *prefix, int frames, int input_index, unsigned bpl,
                       int use_dmabuf, size_t bufsize_hint, int nbufs,
                       const uint32_t *ctrl_ids, const int32_t *ctrl_vals, int nctrls) {
    struct v4l2_format fmt;
    int setfmt = -1;
    for (int c = 0; c < nctrls; c++) {
        struct v4l2_control ctrl;
        memset(&ctrl, 0, sizeof(ctrl));
        ctrl.id = ctrl_ids[c];
        ctrl.value = ctrl_vals[c];
        if (ioctl(fd, VIDIOC_S_CTRL, &ctrl) == 0) {
            printf("S_CTRL 0x%08x=%d ok\n", ctrl.id, ctrl.value);
        } else {
            printf("S_CTRL 0x%08x=%d: %s\n", ctrl.id, ctrl.value, strerror(errno));
        }
    }
    if (input_index >= 0) {
        // The exynos-is nodes want a node-specific input index (for example
        // 17920 for byrp, /dev/video120). Without it the driver returns EINVAL.
        struct v4l2_input input;
        memset(&input, 0, sizeof(input));
        input.index = (unsigned)input_index;
        if (ioctl(fd, VIDIOC_S_INPUT, &input) == 0) {
            printf("S_INPUT %d ok\n", input_index);
        } else {
            printf("S_INPUT %d: %s\n", input_index, strerror(errno));
        }
        setfmt = try_setfmt(fd, mplane, w, h, fourcc, bpl);
        if (setfmt != 0) printf("S_FMT: %s\n", strerror(errno));
    } else {
        for (int in = 0; in < 5; in++) {
            struct v4l2_input input;
            memset(&input, 0, sizeof(input));
            input.index = in;
            int sr = ioctl(fd, VIDIOC_S_INPUT, &input);
            int se = errno;
            if (sr != 0) {
                if (in == 0) printf("S_INPUT 0: %s\n", strerror(se));
                break;
            }
            setfmt = try_setfmt(fd, mplane, w, h, fourcc, bpl);
            if (setfmt == 0) {
                printf("S_FMT accepted with input %d\n", in);
                break;
            }
            printf("S_FMT with input %d: %s\n", in, strerror(errno));
        }
    }
    if (setfmt != 0) {
        fprintf(stderr, "VIDIOC_S_FMT failed on this node\n");
        return 1;
    }

    memset(&fmt, 0, sizeof(fmt));
    fmt.type = mplane ? V4L2_BUF_TYPE_VIDEO_CAPTURE_MPLANE : V4L2_BUF_TYPE_VIDEO_CAPTURE;
    int gfmt_ok = (xioctl(fd, VIDIOC_G_FMT, &fmt, "VIDIOC_G_FMT") == 0);

    unsigned aw = w, ah = h, stride = bpl, sizeimage = 0;
    char fc[5];
    fourcc_str(fourcc, fc);
    if (gfmt_ok) {
        if (!mplane) {
            if (fmt.fmt.pix.width) aw = fmt.fmt.pix.width;
            if (fmt.fmt.pix.height) ah = fmt.fmt.pix.height;
            if (fmt.fmt.pix.bytesperline) stride = fmt.fmt.pix.bytesperline;
            sizeimage = fmt.fmt.pix.sizeimage;
            if (fmt.fmt.pix.pixelformat) fourcc_str(fmt.fmt.pix.pixelformat, fc);
        } else {
            if (fmt.fmt.pix_mp.width) aw = fmt.fmt.pix_mp.width;
            if (fmt.fmt.pix_mp.height) ah = fmt.fmt.pix_mp.height;
            if (fmt.fmt.pix_mp.plane_fmt[0].bytesperline)
                stride = fmt.fmt.pix_mp.plane_fmt[0].bytesperline;
            sizeimage = fmt.fmt.pix_mp.plane_fmt[0].sizeimage;
            if (fmt.fmt.pix_mp.pixelformat) fourcc_str(fmt.fmt.pix_mp.pixelformat, fc);
        }
    }
    printf("driver accepted: %ux%u fmt=%s stride=%u sizeimage=%u planes=%s\n", aw, ah, fc,
           stride, sizeimage, mplane ? "multi" : "single");

    if (nbufs <= 0) nbufs = use_dmabuf ? 8 : 4;
    if (nbufs > MAXBUF) nbufs = MAXBUF;

    struct v4l2_requestbuffers req;
    memset(&req, 0, sizeof(req));
    req.count = (unsigned)nbufs;
    req.type = fmt.type;
    req.memory = use_dmabuf ? V4L2_MEMORY_DMABUF : V4L2_MEMORY_MMAP;
    if (xioctl(fd, VIDIOC_REQBUFS, &req, "VIDIOC_REQBUFS") != 0) return 1;
    if (req.count > MAXBUF) req.count = MAXBUF;

    size_t need = bufsize_hint;
    if (!need && sizeimage) need = sizeimage;
    if (!need) need = stride ? (size_t)stride * ah : (size_t)aw * ah * 2;
    need = (need + 4095) & ~(size_t)4095;
    if (use_dmabuf) printf("buffers: %u x %zu bytes DMABUF\n", req.count, need);

    struct buf bufs[MAXBUF];
    memset(bufs, 0, sizeof(bufs));
    for (unsigned i = 0; i < req.count; i++) {
        if (use_dmabuf) {
            int dfd = alloc_dmabuf(need);
            if (dfd < 0) {
                fprintf(stderr, "dma_heap alloc failed\n");
                return 1;
            }
            void *p = mmap(NULL, need, PROT_READ | PROT_WRITE, MAP_SHARED, dfd, 0);
            if (p == MAP_FAILED) {
                fprintf(stderr, "mmap dmabuf %u: %s\n", i, strerror(errno));
                close(dfd);
                return 1;
            }
            bufs[i].start = p;
            bufs[i].len = need;
            bufs[i].fd = dfd;
        } else {
            struct v4l2_buffer b;
            struct v4l2_plane planes[VIDEO_MAX_PLANES];
            memset(&b, 0, sizeof(b));
            memset(planes, 0, sizeof(planes));
            b.type = fmt.type;
            b.memory = V4L2_MEMORY_MMAP;
            b.index = i;
            if (mplane) {
                b.m.planes = planes;
                b.length = 1;
            }
            if (xioctl(fd, VIDIOC_QUERYBUF, &b, "VIDIOC_QUERYBUF") != 0) return 1;
            size_t len = mplane ? planes[0].length : b.length;
            off_t off = mplane ? planes[0].m.mem_offset : b.m.offset;
            bufs[i].len = len;
            bufs[i].start = mmap(NULL, len, PROT_READ | PROT_WRITE, MAP_SHARED, fd, off);
            if (bufs[i].start == MAP_FAILED) {
                fprintf(stderr, "mmap %u: %s\n", i, strerror(errno));
                return 1;
            }
        }
    }
    for (unsigned i = 0; i < req.count; i++) {
        struct v4l2_buffer b;
        struct v4l2_plane planes[VIDEO_MAX_PLANES];
        memset(&b, 0, sizeof(b));
        memset(planes, 0, sizeof(planes));
        b.type = fmt.type;
        b.memory = use_dmabuf ? V4L2_MEMORY_DMABUF : V4L2_MEMORY_MMAP;
        b.index = i;
        if (mplane) {
            b.m.planes = planes;
            b.length = 1;
            if (use_dmabuf) {
                planes[0].length = (unsigned)bufs[i].len;
                planes[0].m.fd = bufs[i].fd;
            }
        }
        if (use_dmabuf && !mplane) {
            b.m.fd = bufs[i].fd;
            b.length = (unsigned)bufs[i].len;
        }
        if (xioctl(fd, VIDIOC_QBUF, &b, "VIDIOC_QBUF") != 0) return 1;
    }
    enum v4l2_buf_type type = fmt.type;
    if (xioctl(fd, VIDIOC_STREAMON, &type, "VIDIOC_STREAMON") != 0) return 1;

    int got = 0;
    for (int f = 0; f < frames; f++) {
        struct v4l2_buffer b;
        struct v4l2_plane planes[VIDEO_MAX_PLANES];
        memset(&b, 0, sizeof(b));
        memset(planes, 0, sizeof(planes));
        b.type = fmt.type;
        b.memory = use_dmabuf ? V4L2_MEMORY_DMABUF : V4L2_MEMORY_MMAP;
        if (mplane) {
            b.m.planes = planes;
            b.length = 1;
        }
        if (xioctl(fd, VIDIOC_DQBUF, &b, "VIDIOC_DQBUF") != 0) break;
        size_t used = mplane ? planes[0].bytesused : b.bytesused;
        if (used == 0 || used > bufs[b.index].len) used = bufs[b.index].len;
        char out[512];
        snprintf(out, sizeof(out), "%s_%04d_%ux%u_%s.raw", prefix, f, aw, ah, fc);
        FILE *o = fopen(out, "wb");
        if (!o) {
            fprintf(stderr, "%s: %s\n", out, strerror(errno));
        } else {
            size_t wr = fwrite(bufs[b.index].start, 1, used, o);
            fclose(o);
            printf("wrote %s (%zu bytes, stride %u)\n", out, wr, stride);
            got++;
        }
        if (xioctl(fd, VIDIOC_QBUF, &b, "VIDIOC_QBUF (again)") != 0) break;
    }
    type = fmt.type;
    xioctl(fd, VIDIOC_STREAMOFF, &type, "VIDIOC_STREAMOFF");

    for (unsigned i = 0; i < req.count; i++) {
        munmap(bufs[i].start, bufs[i].len);
        if (bufs[i].fd > 0) close(bufs[i].fd);
    }
    return got == frames ? 0 : 1;
}

int main(int argc, char **argv) {
    if (argc < 2) {
        fprintf(stderr,
                "usage:\n  %s list\n  %s cap [--mplane] [--input N] [--bpl N] "
                "[--dmabuf] [--bufsize N] [--bufs N] <node> <WxH> <FOURCC> "
                "<out-prefix> [count]\n", argv[0], argv[0]);
        return 2;
    }
    if (!strcmp(argv[1], "list")) return cmd_list();
    if (strcmp(argv[1], "cap")) {
        fprintf(stderr, "unknown command %s\n", argv[1]);
        return 2;
    }
    int a = 2, mplane = 0, input_index = -1, use_dmabuf = 0, nbufs = 0, nctrls = 0;
    unsigned bpl = 0;
    size_t bufsize_hint = 0;
    uint32_t ctrl_ids[16];
    int32_t ctrl_vals[16];
    while (a < argc && argv[a][0] == '-' && argv[a][1] == '-') {
        if (!strcmp(argv[a], "--mplane")) { mplane = 1; a++; }
        else if (!strcmp(argv[a], "--dmabuf")) { use_dmabuf = 1; a++; }
        else if (!strcmp(argv[a], "--input") && a + 1 < argc) { input_index = atoi(argv[a + 1]); a += 2; }
        else if (!strcmp(argv[a], "--bpl") && a + 1 < argc) { bpl = (unsigned)atoi(argv[a + 1]); a += 2; }
        else if (!strcmp(argv[a], "--bufsize") && a + 1 < argc) { bufsize_hint = (size_t)strtoull(argv[a + 1], NULL, 0); a += 2; }
        else if (!strcmp(argv[a], "--bufs") && a + 1 < argc) { nbufs = atoi(argv[a + 1]); a += 2; }
        else if (!strcmp(argv[a], "--ctrl") && a + 1 < argc && nctrls < 16) {
            char *colon = strchr(argv[a + 1], ':');
            if (colon) {
                *colon = 0;
                ctrl_ids[nctrls] = (uint32_t)strtoul(argv[a + 1], NULL, 0);
                ctrl_vals[nctrls] = (int32_t)strtol(colon + 1, NULL, 0);
                nctrls++;
            }
            a += 2;
        }
        else break;
    }
    if (argc < a + 5) {
        fprintf(stderr, "cap needs: node WxH FOURCC out-prefix [count]\n");
        return 2;
    }
    const char *node = argv[a];
    int w = 0, h = 0;
    if (sscanf(argv[a + 1], "%dx%d", &w, &h) != 2 || w <= 0 || h <= 0) {
        fprintf(stderr, "bad size %s\n", argv[a + 1]);
        return 2;
    }
    uint32_t fourcc = parse_fourcc(argv[a + 2]);
    const char *prefix = argv[a + 3];
    int frames = argc > a + 4 ? atoi(argv[a + 4]) : 1;
    if (frames <= 0) frames = 1;

    int fd = open(node, O_RDWR);
    if (fd < 0) {
        fprintf(stderr, "%s: %s (need root?)\n", node, strerror(errno));
        return 1;
    }
    int rc = capture_one(fd, mplane, (unsigned)w, (unsigned)h, fourcc, prefix, frames,
                         input_index, bpl, use_dmabuf, bufsize_hint, nbufs,
                         ctrl_ids, ctrl_vals, nctrls);
    close(fd);
    return rc;
}
