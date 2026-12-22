import 'dart:async';
import 'package:flutter/services.dart';
import 'package:material_3_expressive/material_3_expressive.dart';
import 'package:material_ui/material_ui.dart';

import 'expressive/dextop_widgets.dart';
import 'expressive/vdex_typography.dart';

/// Home card controlling the built-in Vdex Display server so a phone, tablet,
/// or Android TV running the Vdex Display companion app can connect over
/// password-protected AES-256-GCM Wi-Fi LAN (NSD/JmDNS) or wired USB OTG.
class VdexDisplayCard extends StatefulWidget {
  const VdexDisplayCard({super.key});

  @override
  State<VdexDisplayCard> createState() => _VdexDisplayCardState();
}

class _VdexDisplayCardState extends State<VdexDisplayCard>
    with WidgetsBindingObserver {
  static const MethodChannel _channel = MethodChannel('app.freedextop/display');

  final TextEditingController _passwordController = TextEditingController();
  bool _running = false;
  bool _connected = false;
  bool _mirrorMode = false;
  bool _companionOnly = false;
  String _position = 'right';
  bool _busy = false;
  int _port = 47920;
  int _bitrateMbps = 10;
  String _clientAddress = '';
  String _activePassword = '';
  String _connectionState = 'idle';
  String _transport = '';
  String _errorMessage = '';
  List<String> _addresses = const [];
  Timer? _pollTimer;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    _refresh();
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    _pollTimer?.cancel();
    _passwordController.dispose();
    super.dispose();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.resumed) {
      _refresh();
    } else if (state == AppLifecycleState.paused) {
      _pollTimer?.cancel();
      _pollTimer = null;
    }
  }

  void _syncPolling(bool active) {
    if (active) {
      _pollTimer ??=
          Timer.periodic(const Duration(seconds: 2), (_) => _refresh());
    } else {
      _pollTimer?.cancel();
      _pollTimer = null;
    }
  }

  Future<void> _refresh() async {
    try {
      final raw = await _channel
          .invokeMapMethod<String, dynamic>('displayShareStatus');
      if (!mounted || raw == null) return;
      _apply(raw);
    } catch (e) {
      if (!mounted) return;
      setState(() => _errorMessage = 'Could not read Vdex Display status: $e');
    }
  }

  void _apply(Map<String, dynamic> raw) {
    setState(() {
      _running = raw['running'] == true;
      _connected = raw['connected'] == true;
      _mirrorMode = raw['mirrorMode'] == true;
      _companionOnly = raw['companionOnly'] == true;
      _position = (raw['position'] as String?) ?? _position;
      _port = (raw['port'] as int?) ?? 47920;
      _bitrateMbps = (raw['bitrateMbps'] as int?) ?? _bitrateMbps;
      _clientAddress = (raw['clientAddress'] as String?) ?? '';
      _activePassword = (raw['password'] as String?) ?? '';
      _connectionState = (raw['connectionState'] as String?) ??
          (_connected ? 'streaming' : _running ? 'listening' : 'idle');
      _transport = (raw['transport'] as String?) ?? '';
      _errorMessage = (raw['error'] as String?) ?? '';
      _addresses = ((raw['addresses'] as List?) ?? const [])
          .whereType<String>()
          .toList(growable: false);
    });
    _syncPolling(_running);
  }

  Future<void> _toggle() async {
    if (_busy) return;
    setState(() {
      _busy = true;
      _errorMessage = '';
    });
    try {
      final Map<String, dynamic>? raw;
      if (_running) {
        raw = await _channel
            .invokeMapMethod<String, dynamic>('stopDisplayShare');
      } else {
        final customPass = _passwordController.text.trim();
        raw = await _channel.invokeMapMethod<String, dynamic>(
          'startDisplayShare',
          {
            'mirrorMode': _mirrorMode,
            'bitrateMbps': _bitrateMbps,
            'companionOnly': _companionOnly && !_mirrorMode,
            'position': _position,
            if (customPass.isNotEmpty) 'password': customPass,
          },
        );
      }
      if (mounted && raw != null) _apply(raw);
    } catch (e) {
      if (mounted) {
        setState(() {
          _errorMessage = _running
              ? 'Failed to stop Vdex Display: $e'
              : 'Failed to start Vdex Display: $e';
        });
      }
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  void _copyWithFeedback(String value, String label) {
    Clipboard.setData(ClipboardData(text: value));
    final messenger = ScaffoldMessenger.maybeOf(context);
    messenger?.hideCurrentSnackBar();
    messenger?.showSnackBar(
      SnackBar(
        content: Text('$label copied'),
        duration: const Duration(seconds: 2),
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final textTheme = Theme.of(context).textTheme;
    final hostHint = _addresses.isNotEmpty
        ? '${_addresses.first}:$_port'
        : 'USB OTG or 127.0.0.1:$_port';
    final statusBadge = switch (_connectionState) {
      'streaming' => _transport == 'usb' ? 'USB OTG' : 'Wi-Fi LAN',
      'authenticating' => 'Pairing…',
      'listening' => 'Listening',
      'error' => 'Error',
      _ => 'Off',
    };

    return M3ECard(
      variant: M3ECardVariant.filled,
      color: _running
          ? scheme.primaryContainer.withValues(alpha: 0.45)
          : scheme.surfaceContainerLow,
      borderRadius: BorderRadius.circular(24),
      padding: const EdgeInsets.all(16),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Row(
            children: [
              Container(
                width: 40,
                height: 40,
                decoration: BoxDecoration(
                  color: _running
                      ? scheme.primaryContainer
                      : scheme.surfaceContainerHigh,
                  borderRadius: BorderRadius.circular(12),
                ),
                child: Icon(
                  _connected
                      ? M3EIcons.connected_tv_outlined
                      : M3EIcons.cast_rounded,
                  size: 20,
                  color: _running
                      ? scheme.onPrimaryContainer
                      : scheme.onSurfaceVariant,
                ),
              ),
              const SizedBox(width: 12),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Wrap(
                      spacing: 8,
                      runSpacing: 4,
                      crossAxisAlignment: WrapCrossAlignment.center,
                      children: [
                        ExpressiveFlexText(
                          'Vdex Display',
                          fontSize: 16,
                          baseWeight: 620,
                          activeWeight: 720,
                          isActive: _running,
                          color: scheme.onSurface,
                        ),
                        Container(
                          padding: const EdgeInsets.symmetric(
                            horizontal: 8,
                            vertical: 2,
                          ),
                          decoration: BoxDecoration(
                            color: _connected
                                ? scheme.primary
                                : _running
                                    ? scheme.secondaryContainer
                                    : scheme.surfaceContainerHigh,
                            borderRadius: BorderRadius.circular(999),
                          ),
                          child: Text(
                            statusBadge,
                            style: textTheme.labelSmall?.copyWith(
                              color: _connected
                                  ? scheme.onPrimary
                                  : _running
                                      ? scheme.onSecondaryContainer
                                      : scheme.onSurfaceVariant,
                              fontWeight: FontWeight.w600,
                            ),
                          ),
                        ),
                      ],
                    ),
                    const SizedBox(height: 2),
                    Text(
                      _connected
                          ? 'Streaming to $_clientAddress ($_bitrateMbps Mbps)'
                          : _running
                              ? 'Ready at $hostHint (AES-256-GCM)'
                              : 'Extend or mirror to another Android phone, tablet, or TV',
                      style: textTheme.bodySmall?.copyWith(
                        color: scheme.onSurfaceVariant,
                      ),
                    ),
                  ],
                ),
              ),
              const SizedBox(width: 12),
              if (_running)
                M3EButton.filled(
                  size: M3EButtonSize.sm,
                  decoration: dextopButtonColors(
                    background: scheme.error,
                    foreground: scheme.onError,
                  ),
                  onPressed: _busy ? null : _toggle,
                  label: const Text('Stop'),
                )
              else
                M3EButton.tonal(
                  size: M3EButtonSize.sm,
                  onPressed: _busy ? null : _toggle,
                  label: const Text('Share'),
                ),
            ],
          ),
          if (_errorMessage.isNotEmpty) ...[
            const SizedBox(height: 10),
            Container(
              padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
              decoration: BoxDecoration(
                color: scheme.errorContainer,
                borderRadius: BorderRadius.circular(12),
              ),
              child: Row(
                children: [
                  Icon(
                    M3EIcons.error_outline_rounded,
                    size: 16,
                    color: scheme.onErrorContainer,
                  ),
                  const SizedBox(width: 8),
                  Expanded(
                    child: Text(
                      _errorMessage,
                      style: textTheme.bodySmall?.copyWith(
                        color: scheme.onErrorContainer,
                      ),
                    ),
                  ),
                ],
              ),
            ),
          ],
          const SizedBox(height: 12),
          if (_running && _activePassword.isNotEmpty) ...[
            Container(
              padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 10),
              decoration: BoxDecoration(
                color: scheme.surfaceContainerHigh,
                borderRadius: BorderRadius.circular(14),
              ),
              child: Row(
                children: [
                  Icon(
                    M3EIcons.lock_rounded,
                    size: 18,
                    color: scheme.primary,
                  ),
                  const SizedBox(width: 10),
                  Expanded(
                    child: Text(
                      'OTA password: $_activePassword',
                      style: textTheme.labelLarge?.copyWith(
                        color: scheme.onSurface,
                        letterSpacing: 1.1,
                      ),
                    ),
                  ),
                  if (_addresses.isNotEmpty)
                    InkWell(
                      borderRadius: BorderRadius.circular(10),
                      onTap: () => _copyWithFeedback(hostHint, 'Host address'),
                      child: Padding(
                        padding: const EdgeInsets.symmetric(
                          horizontal: 8,
                          vertical: 4,
                        ),
                        child: Text(
                          'Copy IP',
                          style: textTheme.labelMedium?.copyWith(
                            color: scheme.onSurfaceVariant,
                            fontWeight: FontWeight.w600,
                          ),
                        ),
                      ),
                    ),
                  InkWell(
                    borderRadius: BorderRadius.circular(10),
                    onTap: () =>
                        _copyWithFeedback(_activePassword, 'OTA password'),
                    child: Padding(
                      padding: const EdgeInsets.symmetric(
                        horizontal: 8,
                        vertical: 4,
                      ),
                      child: Text(
                        'Copy',
                        style: textTheme.labelMedium?.copyWith(
                          color: scheme.primary,
                          fontWeight: FontWeight.w600,
                        ),
                      ),
                    ),
                  ),
                ],
              ),
            ),
          ] else if (!_running) ...[
            TextField(
              controller: _passwordController,
              decoration: InputDecoration(
                isDense: true,
                hintText: 'Custom password (optional)',
                prefixIcon: const Icon(M3EIcons.lock_rounded, size: 18),
                filled: true,
                fillColor: scheme.surfaceContainerHigh,
                border: OutlineInputBorder(
                  borderRadius: BorderRadius.circular(14),
                  borderSide: BorderSide.none,
                ),
              ),
            ),
            const SizedBox(height: 10),
            DextopChoiceGroup<int>(
              choices: const [
                (6, '6 Mbps', M3EIcons.speed_rounded),
                (10, '10 Mbps', M3EIcons.speed_rounded),
                (16, '16 Mbps', M3EIcons.speed_rounded),
              ],
              selected: _bitrateMbps,
              onSelected: (mbps) => setState(() => _bitrateMbps = mbps),
            ),
          ],
          const SizedBox(height: 10),
          DextopChoiceGroup<bool>(
            choices: const [
              (false, 'Secondary display', M3EIcons.desktop_windows_rounded),
              (true, 'Mirror', M3EIcons.fit_screen_rounded),
            ],
            selected: _mirrorMode,
            onSelected: _running
                ? null
                : (mirror) => setState(() {
                      _mirrorMode = mirror;
                      if (mirror) _companionOnly = false;
                    }),
          ),
          if (!_mirrorMode) ...[
            const SizedBox(height: 10),
            Container(
              padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 8),
              decoration: BoxDecoration(
                color: scheme.surfaceContainerHigh,
                borderRadius: BorderRadius.circular(14),
              ),
              child: Row(
                children: [
                  Expanded(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text(
                          'Render on companion only',
                          style: textTheme.labelLarge?.copyWith(
                            color: scheme.onSurface,
                            fontWeight: FontWeight.w600,
                          ),
                        ),
                        Text(
                          'Start desktop on secondary device without rendering locally',
                          style: textTheme.bodySmall?.copyWith(
                            color: scheme.onSurfaceVariant,
                          ),
                        ),
                      ],
                    ),
                  ),
                  Switch(
                    value: _companionOnly,
                    onChanged: _running
                        ? null
                        : (v) => setState(() => _companionOnly = v),
                  ),
                ],
              ),
            ),
            const SizedBox(height: 10),
            DextopChoiceGroup<String>(
              choices: const [
                ('left', 'Left', M3EIcons.arrow_back_rounded),
                ('right', 'Right', M3EIcons.arrow_forward_rounded),
                ('top', 'Top', M3EIcons.arrow_upward_rounded),
                ('bottom', 'Bottom', M3EIcons.arrow_downward_rounded),
              ],
              selected: _position,
              onSelected: (pos) async {
                setState(() => _position = pos);
                try {
                  await _channel.invokeMethod<String>(
                    'setDisplaySharePosition',
                    {'position': pos},
                  );
                } catch (_) {}
              },
            ),
          ],
        ],
      ),
    );
  }
}
