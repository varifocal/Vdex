# Android Auto (CarDex)

Vdex includes Android Auto support across `:app` (`AndroidAutoMirrorActivity.kt`, `CardexRelayService.kt`, `CardexRecoveryReceiver.kt`, `DextopAutoShell.kt`, `AutoWorkspace.kt`) and two companion Gradle modules included in `android/settings.gradle.kts`:

- **`:cardex`** (`android/cardex/`)
- **`:cardexdriving`** (`android/cardexdriving/`)

## Testing with Desktop Head Unit (DHU)

Ready-to-use DHU configuration profiles live in [`docs/android-auto/dhu/`](https://github.com/varifocal/Vdex/tree/master/docs/android-auto/dhu).

### Launch DHU

```sh
DHU="$ANDROID_SDK_ROOT/extras/google/auto/desktop-head-unit"
"$DHU" -c "$PWD/docs/android-auto/dhu/dhu-parked-small-landscape.ini"
```

Once DHU is running, enter `restrict none` in the DHU console to simulate a parked state, or `restrict all` to simulate driving restrictions. All profiles enable `driving_status`, `parking_brake`, `gear`, and `speed` sensors so you can toggle parked/driving states interactively.

### Included DHU profiles

| Profile | Target screen geometry |
| --- | --- |
| `dhu-parked-small-landscape.ini` | Standard `800x480` landscape head unit |
| `dhu-parked-wide-landscape.ini` | Ultrawide landscape (`1920x1080`, effective `1920x484`) |
| `dhu-parked-hdplus-landscape.ini` | HD+ landscape (`1920x1080`, centered `1600x900` crop) |
| `dhu-parked-portrait.ini` | Portrait head unit (`1920x1080`, centered `1042x1080` crop) |
| `dhu-parked-subaru-portrait.ini` | Narrow Subaru-style portrait (`1920x1080`, centered `600x1080` crop) |

DHU 2.0 only accepts `800x480`, `1280x720`, and `1920x1080` video modes, so the portrait and HD+ profiles use `1920x1080` with crop margins instead of non-standard resolutions.
