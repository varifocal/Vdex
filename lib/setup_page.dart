import 'dart:async';

import 'package:flutter/services.dart';
import 'package:material_3_expressive/material_3_expressive.dart';
import 'package:material_ui/material_ui.dart';

import 'expressive/vdex_typography.dart';
import 'package:shared_preferences/shared_preferences.dart';

import 'native_display_events.dart';
import 'expressive/dextop_expressive.dart';
import 'expressive/dextop_widgets.dart';

/// Direct single-screen Shizuku setup gate with zero intro/tutorial clutter.
class DextopSetupPage extends StatefulWidget {
  const DextopSetupPage({required this.onCompleted, super.key});

  final VoidCallback onCompleted;

  @override
  State<DextopSetupPage> createState() => _DextopSetupPageState();
}

class _DextopSetupPageState extends State<DextopSetupPage>
    with WidgetsBindingObserver {
  static const _channel = MethodChannel('app.freedextop/display');

  bool loading = true;
  bool requesting = false;
  bool shizukuInstalled = false;
  bool shizukuRunning = false;
  bool shizukuGranted = false;
  bool overlayGranted = false;
  bool _autoPromptedShizuku = false;
  String? errorMessage;
  Timer? _pollTimer;
  StreamSubscription<MethodCall>? _shizukuSub;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    _refresh();
    _shizukuSub = NativeDisplayEvents.stream
        .where((call) => call.method == 'shizukuStatusChanged')
        .listen((_) => _refresh(silent: true));
    _startPollTimer();
  }

  @override
  void dispose() {
    _shizukuSub?.cancel();
    _pollTimer?.cancel();
    WidgetsBinding.instance.removeObserver(this);
    super.dispose();
  }

  void _startPollTimer() {
    _pollTimer?.cancel();
    _pollTimer = Timer.periodic(const Duration(seconds: 2), (_) => _refresh(silent: true));
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.resumed) {
      _startPollTimer();
      _refresh(silent: true);
    } else if (state == AppLifecycleState.paused ||
        state == AppLifecycleState.inactive ||
        state == AppLifecycleState.detached) {
      _pollTimer?.cancel();
      _pollTimer = null;
    }
  }

  Future<void> _refresh({bool silent = false}) async {
    if (!silent && mounted) {
      setState(() {
        loading = true;
        errorMessage = null;
      });
    }
    try {
      final map = await _channel.invokeMapMethod<String, dynamic>('status') ?? {};
      final installed = map['shizukuInstalled'] == true;
      final running = map['shizukuRunning'] == true;
      final granted = map['shizukuGranted'] == true;
      final overlay = map['overlayGranted'] == true;
      if (!mounted) return;
      setState(() {
        loading = false;
        shizukuInstalled = installed;
        shizukuRunning = running;
        shizukuGranted = granted;
        overlayGranted = overlay;
      });
      if (installed && running && !granted && !_autoPromptedShizuku && !requesting) {
        _autoPromptedShizuku = true;
        unawaited(_requestShizuku());
      }
      if (granted && overlay) {
        await _completeSetup();
      }
    } catch (e) {
      if (!mounted) return;
      setState(() {
        loading = false;
        errorMessage = '$e';
      });
    }
  }

  Future<void> _openShizuku() async {
    try {
      await _channel.invokeMethod('openShizuku');
    } catch (e) {
      if (mounted) setState(() => errorMessage = '$e');
    }
  }

  Future<void> _requestShizuku() async {
    setState(() {
      requesting = true;
      errorMessage = null;
    });
    try {
      await _channel.invokeMethod('requestShizuku');
      await _refresh(silent: true);
    } catch (e) {
      if (mounted) setState(() => errorMessage = '$e');
    } finally {
      if (mounted) setState(() => requesting = false);
    }
  }

  Future<void> _requestOverlayPermission() async {
    setState(() => errorMessage = null);
    try {
      await _channel.invokeMethod('requestOverlayPermission');
      await _refresh(silent: true);
    } catch (e) {
      if (mounted) setState(() => errorMessage = '$e');
    }
  }

  Future<void> _completeSetup() async {
    _shizukuSub?.cancel();
    _pollTimer?.cancel();
    final prefs = await SharedPreferences.getInstance();
    await prefs.setBool('setup_completed', true);
    if (mounted) widget.onCompleted();
  }

  Widget _stepRow(
    BuildContext context, {
    required String title,
    required String subtitle,
    required bool done,
    required IconData icon,
  }) {
    final colors = Theme.of(context).colorScheme;
    return M3EListItem(
      leading: Container(
        width: 40,
        height: 40,
        decoration: BoxDecoration(
          color: done ? colors.primaryContainer : colors.surfaceContainerHighest,
          borderRadius: BorderRadius.circular(14),
        ),
        child: Icon(
          done ? M3EIcons.check_rounded : icon,
          color: done ? colors.onPrimaryContainer : colors.onSurfaceVariant,
          size: 20,
        ),
      ),
      headline: title,
      supportingText: subtitle,
      supportingMaxLines: 2,
    );
  }

  @override
  Widget build(BuildContext context) {
    final colors = Theme.of(context).colorScheme;
    final text = Theme.of(context).textTheme;
    return EnsureDextopExpressive(
      child: Scaffold(
        backgroundColor: colors.surface,
        body: SafeArea(
          child: Center(
            child: ConstrainedBox(
              constraints: const BoxConstraints(maxWidth: 520),
              child: ListView(
                padding: const EdgeInsets.fromLTRB(20, 32, 20, 32),
                children: [
                  Row(
                    children: [
                      const VdexLogoMark(
                        size: 56,
                        badged: true,
                        borderRadius: 18,
                      ),
                      const SizedBox(width: 16),
                      Expanded(
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            Text('Shizuku setup', style: text.headlineSmall),
                            const SizedBox(height: 2),
                            Text(
                              'Vdex connects directly through Shizuku.',
                              style: text.bodyMedium?.copyWith(
                                color: colors.onSurfaceVariant,
                              ),
                            ),
                          ],
                        ),
                      ),
                    ],
                  ),
                  const SizedBox(height: 24),
                  DextopGroup(
                    children: [
                      _stepRow(
                        context,
                        title: 'Install Shizuku',
                        subtitle: shizukuInstalled
                            ? 'Shizuku is installed on this device'
                            : 'Install Shizuku to provide shell privileges',
                        done: shizukuInstalled,
                        icon: M3EIcons.download_rounded,
                      ),
                      _stepRow(
                        context,
                        title: 'Start Shizuku service',
                        subtitle: shizukuRunning
                            ? 'Shizuku binder is active'
                            : 'Open Shizuku and start the service via Wireless debugging or ADB',
                        done: shizukuRunning,
                        icon: M3EIcons.play_arrow_rounded,
                      ),
                      _stepRow(
                        context,
                        title: 'Authorize Vdex',
                        subtitle: shizukuGranted
                            ? 'Permission granted'
                            : 'Approve Vdex in the Shizuku permission prompt',
                        done: shizukuGranted,
                        icon: M3EIcons.verified_user_outlined,
                      ),
                      _stepRow(
                        context,
                        title: 'Display over other apps',
                        subtitle: overlayGranted
                            ? 'Overlay permission granted'
                            : 'Required for Vdex Book desktop overlays and floating windows',
                        done: overlayGranted,
                        icon: M3EIcons.layers_outlined,
                      ),
                    ],
                  ),
                  if (errorMessage != null) ...[
                    const SizedBox(height: 14),
                    M3ECard(
                      variant: M3ECardVariant.filled,
                      color: colors.errorContainer,
                      borderRadius: BorderRadius.circular(18),
                      padding: const EdgeInsets.all(14),
                      child: Text(
                        errorMessage!,
                        style: text.bodySmall?.copyWith(
                          color: colors.onErrorContainer,
                        ),
                      ),
                    ),
                  ],
                  const SizedBox(height: 24),
                  if (!shizukuInstalled || !shizukuRunning)
                    M3EButton.filled(
                      onPressed: loading ? null : _openShizuku,
                      icon: const Icon(M3EIcons.open_in_new_rounded),
                      label: Text(
                        shizukuInstalled ? 'Open Shizuku' : 'Install Shizuku',
                      ),
                    )
                  else if (!shizukuGranted)
                    M3EButton.filled(
                      onPressed: requesting ? null : _requestShizuku,
                      icon: requesting
                          ? const SizedBox.square(
                              dimension: 18,
                              child: M3ELoadingIndicator(size: 18),
                            )
                          : const Icon(M3EIcons.verified_user_rounded),
                      label: const Text('Authorize Vdex'),
                    )
                  else if (!overlayGranted)
                    M3EButton.filled(
                      onPressed: loading ? null : _requestOverlayPermission,
                      icon: const Icon(M3EIcons.layers_rounded),
                      label: const Text('Allow display over other apps'),
                    ),
                  const SizedBox(height: 10),
                  M3EButton.tonal(
                    onPressed: loading ? null : _refresh,
                    icon: const Icon(M3EIcons.refresh_rounded),
                    label: const Text('Check Shizuku status'),
                  ),
                ],
              ),
            ),
          ),
        ),
      ),
    );
  }
}
