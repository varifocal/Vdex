# External Displays & Cast

## External monitor modes

Under **Monitors & shortcuts** on the Vdex home screen, choose how Vdex handles a wired USB-C / HDMI external display:

| Mode | Behavior |
| --- | --- |
| **Off** | Runs Vdex only on the device's built-in screen |
| **Mirror** | Mirrors the Vdex desktop onto the external monitor |
| **Extend** | Extends the desktop across the device screen and external monitor |
| **External** | Outputs the Vdex desktop exclusively to the external monitor |

You can pair external output with **Laptop mode** from the floating quick panel.

## Google Cast receiver

Vdex includes a Google Cast sender (`DextopCastOptionsProvider.kt`, `DextopCastProtocol.kt`, `DextopCastRouteActivity.kt`, `CastCompatibilityStreamer.kt`) that streams over the Cast Application Framework media channel using the custom namespace:

```text
urn:x-cast:moe.n4tsu.dextop
```

Miracast is intentionally not used.

### Self-hosting the custom Cast receiver

The web receiver source lives in [`docs/google-cast-receiver/`](https://github.com/varifocal/Vdex/tree/master/docs/google-cast-receiver) (`index.html` and `receiver.js`):

1. Host `docs/google-cast-receiver/` on a public HTTPS origin (for example by enabling GitHub Pages on `/docs`).
2. Register that HTTPS URL as a **Custom Web Receiver** in the Google Cast SDK Console.
3. Set `DEXTOP_CAST_RECEIVER_APP_ID=<your-app-id>` in `.env` (or as an environment variable).
4. Rebuild the APK (see [[Building from Source|Building-from-Source]]).
