// bayer_hook: read-only LD_PRELOAD hook for the Exynos camera HAL.
//
// It wraps DeviceNode::dequeueImage (the function that receives every frame
// buffer from a V4L2 node) and copies the first Bayer frames to a directory.
// The original function always runs and its return value is passed through.
//
// The HAL library is loaded with a local linker scope, so dlsym cannot see its
// symbols. The hook finds the load base in /proc/self/maps and adds the
// function offsets of camera.s5e8835.so (SM-A266B build).
//
// Build: see tools/hook/build.sh. Needs root to start the provider with
// LD_PRELOAD. This never changes the HAL library on disk.

#define _GNU_SOURCE
#include <dlfcn.h>
#include <fcntl.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

typedef int (*dequeue_fn)(void *, void **, unsigned int *);
typedef uint32_t (*u32_fn)(void *);
typedef int (*int_fn)(void *);
typedef int (*write_fn)(void *, const char *);
typedef void (*name_fn)(void *, void *);
typedef void *(*buf_fn)(void *, unsigned int);
typedef int (*buf_int_fn)(void *);
typedef long (*buf_long_fn)(void *);
typedef void (*void_fn)(void *);

#define OFF_DEQUEUE_IMAGE 0x1df9d0UL
#define OFF_IMG_PIXEL_FORMAT 0x1cc2b0UL
#define OFF_IMG_WIDTH 0x1cc280UL
#define OFF_IMG_HEIGHT 0x1cc290UL
#define OFF_IMG_WRITE_FILE 0x1ccfd0UL
#define OFF_IMG_NAME 0x1cc1b0UL
#define OFF_IMG_BUFFERS 0x1cc200UL
#define OFF_IMG_BUFFER 0x1cc1f0UL
#define OFF_IMG_BPL 0x1cc690UL
#define OFF_IMG_COMP 0x1cc2f0UL
#define OFF_IMG_SYNC 0x1cd400UL
#define OFF_BUF_SIZE 0x1bbbf0UL
#define OFF_BUF_ADDR 0x1bbc10UL
#define OFF_BUF_FD 0x1bbc00UL

static dequeue_fn real_dequeue;
static u32_fn img_pixelFormat;
static int_fn img_width;
static int_fn img_height;
static write_fn img_writeToFile;
static name_fn img_name;
static int_fn img_buffers;
static buf_fn img_buffer;
static unsigned int (*img_bpl)(void *, unsigned int);
static int_fn img_comp;
static void_fn img_sync;
static int (*buf_size)(void *);
static long (*buf_addr)(void *);
static int (*buf_fd)(void *);
static int resolved;
static int logged;
static int dumped;
static const char *outdir = "/data/local/tmp/bayer_hook";

static void log_line(const char *text) {
    char path[320];
    snprintf(path, sizeof(path), "%s/hook.log", outdir);
    int fd = open(path, O_WRONLY | O_CREAT | O_APPEND, 0666);
    if (fd < 0) return;
    write(fd, text, strlen(text));
    close(fd);
}

// Bayer format tags. The hook copies bytes as-is. Note: the linear BYRP pBAA
// frame is contiguous 10-bit little-endian at 5120 stride with GRBG phase,
// despite the pBAA (SBGGR10P) tag.
static int is_bayer(uint32_t f) {
    switch (f) {
    case 0x41414270: // pBAA
    case 0x41414770: // pGAA
    case 0x41415270: // pRAA
    case 0x41416770: // pgAA
    case 0x43434270: // pBCC
    case 0x43434770: // pGCC
    case 0x43435270: // pRCC
    case 0x43436770: // pgCC
    case 0x4141476f: // oGAA
    case 0x4343426f: // oBCC
    case 0x4141526f: // oRAA
    case 0x4343526f: // oRCC
    case 0x31384142: // BA81
    case 0x30314742: // BG10
    case 0x32314742: // BG12
    case 0x32525942: // BYR2
    case 0x20303159: // Y10
        return 1;
    default:
        return 0;
    }
}

static unsigned long load_base(void) {
    FILE *f = fopen("/proc/self/maps", "r");
    if (!f) return 0;
    char line[512];
    unsigned long base = 0;
    while (fgets(line, sizeof(line), f)) {
        if (!strstr(line, "camera.s5e8835.so")) continue;
        unsigned long start, off;
        char perm[8];
        if (sscanf(line, "%lx-%*lx %7s %lx", &start, perm, &off) == 3 &&
            off == 0) {
            base = start;
            break;
        }
    }
    fclose(f);
    return base;
}

static void resolve(void) {
    if (resolved) return;
    unsigned long base = load_base();
    if (!base) return;
    resolved = 1;
    real_dequeue = (dequeue_fn)(base + OFF_DEQUEUE_IMAGE);
    img_pixelFormat = (u32_fn)(base + OFF_IMG_PIXEL_FORMAT);
    img_width = (int_fn)(base + OFF_IMG_WIDTH);
    img_height = (int_fn)(base + OFF_IMG_HEIGHT);
    img_writeToFile = (write_fn)(base + OFF_IMG_WRITE_FILE);
    img_name = (name_fn)(base + OFF_IMG_NAME);
    img_buffers = (int_fn)(base + OFF_IMG_BUFFERS);
    img_buffer = (buf_fn)(base + OFF_IMG_BUFFER);
    img_bpl = (unsigned int (*)(void *, unsigned int))(base + OFF_IMG_BPL);
    img_comp = (int_fn)(base + OFF_IMG_COMP);
    img_sync = (void_fn)(base + OFF_IMG_SYNC);
    buf_size = (int (*)(void *))(base + OFF_BUF_SIZE);
    buf_addr = (long (*)(void *))(base + OFF_BUF_ADDR);
    buf_fd = (int (*)(void *))(base + OFF_BUF_FD);
    const char *d = getenv("BAYER_HOOK_DIR");
    if (d && *d) outdir = d;
    char line[256];
    snprintf(line, sizeof(line), "resolve: base=%lx dequeue=%p\n", base,
             (void *)real_dequeue);
    log_line(line);
}

// Force SENSOR_BAYER_COMPRESSION to 0 so the Bayer stream stays linear.
// VendorCameraProperty::getPixelCompressionInfo (0x4b3f10) is called from
// VendorCameraScenario::prepareSensorStreamConfig.
static int compinfo_logged;

int hook_compinfo(void *self, int id)
    __asm__("_ZNK20VendorCameraProperty23getPixelCompressionInfoEi");

int hook_compinfo(void *self, int id) {
    (void)self;
    (void)id;
    resolve();
    if (!compinfo_logged) {
        compinfo_logged = 1;
        log_line("compinfo: forced compression 0\n");
    }
    return 0;
}

int hook_dequeue(void *self, void **out, unsigned int *flags)
    __asm__("_ZN10DeviceNode12dequeueImageERP5ImagePj");

int hook_dequeue(void *self, void **out, unsigned int *flags) {
    resolve();
    if (!real_dequeue) return 0;
    int ok = real_dequeue(self, out, flags);
    if (!ok || !out || !*out) return ok;
    if (!img_pixelFormat || !img_width || !img_height) return ok;

    void *img = *out;
    uint32_t fmt = img_pixelFormat(img);
    if (!is_bayer(fmt)) return ok;

    int w = img_width(img);
    int h = img_height(img);
    char line[512];
    int nb = img_buffers ? img_buffers(img) : -1;
    void *b0 = (img_buffer && nb > 0) ? img_buffer(img, 0) : 0;
    int bsz = (b0 && buf_size) ? buf_size(b0) : -1;
    int comp = img_comp ? img_comp(img) : -1;
    if (bsz >= 1000000 && logged < 30) {
        logged++;
        long bad = (b0 && buf_addr) ? buf_addr(b0) : -1;
        int bfd = (b0 && buf_fd) ? buf_fd(b0) : -1;
        int bpl = img_bpl ? img_bpl(img, 0) : -1;
        snprintf(line, sizeof(line),
                 "bayer: fmt=%08x w=%d h=%d nb=%d b0size=%d b0addr=%lx b0fd=%d bpl=%d comp=%d\n",
                 fmt, w, h, nb, bsz, (unsigned long)bad, bfd, bpl, comp);
        log_line(line);
    }
    if (dumped < 4 && w >= 1000 && h >= 1000 && bsz >= 1000000 &&
        img_writeToFile) {
        if (img_sync) img_sync(img);
        char path[320], tmp[352];
        snprintf(path, sizeof(path), "%s/frame_%d_%dx%d_c%d_%08x.raw",
                 outdir, dumped, w, h, comp, fmt);
        snprintf(tmp, sizeof(tmp), "%s.tmp", path);
        int r = img_writeToFile(img, tmp);
        if (r) {
            rename(tmp, path);
        } else {
            unlink(tmp);
        }
        snprintf(line, sizeof(line), "dump: %s -> %d\n", path, r);
        log_line(line);
        dumped++;
    }
    return ok;
}
