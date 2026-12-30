#include <android/log.h>
#include <camera/NdkCameraManager.h>
#include <media/NdkImage.h>
#include <gst/gst.h>

#define PACKAGE "viumcamera"

typedef struct {
    GstDevice parent;
    gint index;
} ViumLens;

typedef GstDeviceClass ViumLensClass;
typedef GstDeviceProvider ViumProvider;
typedef GstDeviceProviderClass ViumProviderClass;
G_DEFINE_TYPE(ViumLens, vium_lens, GST_TYPE_DEVICE)
G_DEFINE_TYPE(ViumProvider, vium_provider, GST_TYPE_DEVICE_PROVIDER)

static GstElement *create_source(GstDevice *device, const gchar *name) {
    GstElement *source = gst_element_factory_make("ahcsrc", name);
    if (!source) {
        __android_log_write(ANDROID_LOG_ERROR, "ViumCamera", "Android camera element unavailable");
        return NULL;
    }
    gchar *id = g_strdup_printf("%d", ((ViumLens *)device)->index);
    g_object_set(source, "device", id, NULL);
    g_free(id);
    return source;
}

static void vium_lens_class_init(ViumLensClass *cls) {
    cls->create_element = create_source;
}

static void vium_lens_init(ViumLens *lens) {
    lens->index = -1;
}

static GstCaps *camera_caps(ACameraMetadata *metadata) {
    ACameraMetadata_const_entry modes;
    GstCaps *caps = gst_caps_new_empty();
    if (ACameraMetadata_getConstEntry(metadata, ACAMERA_SCALER_AVAILABLE_STREAM_CONFIGURATIONS, &modes) != ACAMERA_OK)
        return caps;
    for (uint32_t n = 0; n + 3 < modes.count; n += 4) {
        const int32_t *entry = modes.data.i32 + n;
        if (entry[0] != AIMAGE_FORMAT_YUV_420_888 || entry[3] != 0) continue;
        gst_caps_append_structure(caps, gst_structure_new("video/x-raw",
            "format", G_TYPE_STRING, "NV21",
            "width", G_TYPE_INT, entry[1], "height", G_TYPE_INT, entry[2],
            "framerate", GST_TYPE_FRACTION_RANGE, 1, 1, 30, 1, NULL));
    }
    return caps;
}

static GList *probe(GstDeviceProvider *provider) {
    ACameraManager *manager = ACameraManager_create();
    ACameraIdList *ids = NULL;
    GList *result = NULL;
    if (!manager) return NULL;
    if (ACameraManager_getCameraIdList(manager, &ids) == ACAMERA_OK) {
        for (int n = 0; n < ids->numCameras; n++) {
            ACameraMetadata *metadata = NULL;
            const char *id = ids->cameraIds[n];
            gchar *end;
            gint64 index = g_ascii_strtoll(id, &end, 10);
            if (end == id || *end || index < 0 || index > G_MAXINT) continue;
            if (ACameraManager_getCameraCharacteristics(manager, id, &metadata) != ACAMERA_OK) continue;
            ACameraMetadata_const_entry facing;
            gboolean front = ACameraMetadata_getConstEntry(metadata, ACAMERA_LENS_FACING, &facing) == ACAMERA_OK
                    && facing.count && facing.data.u8[0] == ACAMERA_LENS_FACING_FRONT;
            GstCaps *caps = camera_caps(metadata);
            ACameraMetadata_free(metadata);
            if (!gst_caps_is_empty(caps)) {
                gchar *label = g_strdup_printf("%s camera %s", front ? "Front" : "Rear", id);
                GstStructure *props = gst_structure_new("camera-properties", "device.api", G_TYPE_STRING,
                        "android", "device.path", G_TYPE_STRING, id, "is-default", G_TYPE_BOOLEAN, front, NULL);
                ViumLens *lens = g_object_new(vium_lens_get_type(), "display-name", label,
                        "device-class", "Video/Source", "caps", caps, "properties", props, NULL);
                lens->index = (gint)index;
                result = g_list_append(result, lens);
                gst_structure_free(props);
                g_free(label);
            }
            gst_caps_unref(caps);
        }
        ACameraManager_deleteCameraIdList(ids);
    }
    ACameraManager_delete(manager);
    __android_log_print(ANDROID_LOG_DEBUG, "ViumCamera", "Available cameras: %d", g_list_length(result));
    return result;
}

static void vium_provider_class_init(ViumProviderClass *cls) {
    cls->probe = probe;
    gst_device_provider_class_set_static_metadata(cls, "Android cameras", "Video/Source",
            "Android camera devices for WebKit", "Vium");
}

static void vium_provider_init(ViumProvider *provider) {}

static gboolean register_provider(GstPlugin *plugin) {
    return gst_device_provider_register(plugin, "viumcameras", GST_RANK_PRIMARY, vium_provider_get_type());
}

GST_PLUGIN_DEFINE(GST_VERSION_MAJOR, GST_VERSION_MINOR, viumcamera, "Android cameras",
        register_provider, "1.0", "LGPL", "Vium", "https://github.com/shiaho777/Vium")
