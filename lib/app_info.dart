part of 'main.dart';

class AppInfoPage extends StatefulWidget {
  const AppInfoPage({
    required this.bridge,
    required this.appVersion,
    required this.updateAvailable,
    required this.checking,
    required this.checkSucceeded,
    required this.checkError,
    required this.onCheck,
    required this.onShowUpdate,
    this.embedded = false,
    this.isRunning = false,
    this.showSamsungSettings = true,
    this.onOpenSamsungSettings,
    this.onOpenDiagnosticLog,
    this.onExperimentalFeaturesChanged,
    this.receivePreReleases = false,
    this.onReceivePreReleasesChanged,
    this.vdexDisplayUnlocked = false,
    this.onVdexDisplayUnlocked,
    super.key,
  });

  final NativeBridge bridge;
  final String appVersion;
  final bool updateAvailable;
  final bool checking;
  final bool checkSucceeded;
  final String? checkError;
  final Future<void> Function() onCheck;
  final Future<void> Function() onShowUpdate;
  final bool embedded;
  final bool isRunning;
  final bool showSamsungSettings;
  final VoidCallback? onOpenSamsungSettings;
  final VoidCallback? onOpenDiagnosticLog;
  final VoidCallback? onExperimentalFeaturesChanged;
  final bool receivePreReleases;

  /// Null where updates do not come from GitHub releases (the Play build).
  final ValueChanged<bool>? onReceivePreReleasesChanged;
  final bool vdexDisplayUnlocked;
  final VoidCallback? onVdexDisplayUnlocked;

  @override
  State<AppInfoPage> createState() => _AppInfoPageState();
}

class _AppInfoPageState extends State<AppInfoPage> {
  int _logoTapCount = 0;
  late bool _displayUnlocked = widget.vdexDisplayUnlocked;

  Future<void> _onLogoTapped() async {
    if (_displayUnlocked) {
      M3ESnackbar.show(context, message: 'Vdex Display is already unlocked');
      return;
    }
    _logoTapCount++;
    final remaining = 10 - _logoTapCount;
    if (remaining <= 0) {
      final prefs = await SharedPreferences.getInstance();
      await prefs.setBool('vdex_display_unlocked', true);
      if (!mounted) return;
      setState(() => _displayUnlocked = true);
      widget.onVdexDisplayUnlocked?.call();
      M3ESnackbar.show(
        context,
        message: 'Vdex Display permanently unlocked',
      );
    } else if (_logoTapCount >= 5) {
      M3ESnackbar.show(
        context,
        message: '$remaining more tap${remaining == 1 ? '' : 's'} to unlock Vdex Display',
      );
    }
  }

  @override
  Widget build(BuildContext context) {
    final l = AppLocalizations.of(context);
    final colors = Theme.of(context).colorScheme;
    final displayVersion =
        widget.appVersion.isEmpty ? '1.0-public' : widget.appVersion;
    final content = ListView(
      padding: const EdgeInsets.fromLTRB(16, 12, 16, 32),
      children: [
        M3ECard(
          variant: M3ECardVariant.filled,
          color: colors.surfaceContainerLow,
          borderRadius: BorderRadius.circular(28),
          padding: const EdgeInsets.symmetric(horizontal: 20, vertical: 24),
          child: Column(
            children: [
              GestureDetector(
                onTap: _onLogoTapped,
                child: const VdexLogoMark(
                  size: 92,
                  badged: true,
                  borderRadius: 24,
                ),
              ),
              const SizedBox(height: 16),
              Wrap(
                spacing: 8,
                runSpacing: 8,
                alignment: WrapAlignment.center,
                children: [
                  DextopStatusPill(
                    label: displayVersion,
                    containerColor: colors.primaryContainer,
                    contentColor: colors.onPrimaryContainer,
                  ),
                  DextopStatusPill(
                    label: 'AGPL-3.0',
                    containerColor: colors.secondaryContainer,
                    contentColor: colors.onSecondaryContainer,
                  ),
                  if (_displayUnlocked)
                    DextopStatusPill(
                      label: 'Display Unlocked',
                      containerColor: colors.tertiaryContainer,
                      contentColor: colors.onTertiaryContainer,
                    ),
                ],
              ),
              if (widget.updateAvailable) ...[
                const SizedBox(height: 14),
                M3EButton.tonal(
                  onPressed: widget.onShowUpdate,
                  icon: const Icon(M3EIcons.system_update_alt_rounded),
                  label: Text(l.updateAvailable),
                ),
              ],
            ],
          ),
        ),
        const SizedBox(height: 14),
        FutureBuilder<Map<String, dynamic>>(
          future: widget.bridge.status(),
          builder: (context, snapshot) {
            final info = snapshot.data;
            final included = info?['embeddedPrivilegeIncluded'] == true;
            final selected = info?['embeddedPrivilegeSelected'] == true;
            final binderAlive = info?['shizukuBinderAlive'] == true;
            final granted = info?['shizukuGranted'] == true;
            final notifications = info?['embeddedNotificationGranted'] == true;
            return M3ECard(
              variant: M3ECardVariant.filled,
              color: colors.surfaceContainerLow,
              borderRadius: BorderRadius.circular(24),
              padding: const EdgeInsets.symmetric(vertical: 6),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  M3EListItem(
                    leading: snapshot.connectionState == ConnectionState.waiting
                        ? const SizedBox.square(
                            dimension: 24,
                            child: M3ELoadingIndicator(size: 24),
                          )
                        : Icon(
                            included
                                ? M3EIcons.memory_rounded
                                : M3EIcons.memory_outlined,
                          ),
                    headline: l.appInfoEmbeddedBinder,
                    supportingText: included
                        ? l.appInfoEmbeddedBinderIncluded
                        : l.appInfoEmbeddedBinderNotIncluded,
                  ),
                  if (included && info != null) ...[
                    const M3EDivider(inset: M3EDividerInset.inset),
                    const SizedBox(height: 4),
                    _AppInfoStatusRow(
                      label: l.appInfoEmbeddedBinderProvider,
                      value: selected
                          ? l.appInfoEmbeddedBinderSelected
                          : l.appInfoEmbeddedBinderStandby,
                      active: selected,
                    ).buildRow(context),
                    _AppInfoStatusRow(
                      label: l.appInfoEmbeddedBinderConnection,
                      value: binderAlive
                          ? l.appInfoStatusConnected
                          : l.appInfoStatusDisconnected,
                      active: binderAlive,
                    ).buildRow(context),
                    _AppInfoStatusRow(
                      label: l.appInfoEmbeddedBinderPermission,
                      value: granted
                          ? l.appInfoStatusGranted
                          : l.appInfoStatusNotGranted,
                      active: granted,
                    ).buildRow(context),
                    _AppInfoStatusRow(
                      label: l.appInfoEmbeddedBinderNotifications,
                      value: notifications
                          ? l.appInfoStatusGranted
                          : l.appInfoStatusNotGranted,
                      active: notifications,
                    ).buildRow(context),
                    const SizedBox(height: 4),
                  ],
                ],
              ),
            );
          },
        ),
        const SizedBox(height: 12),
        DextopGroup(
          children: [
            M3EListItem(
              leading: widget.checking
                  ? const SizedBox.square(
                      dimension: 24,
                      child: M3ELoadingIndicator(size: 24),
                    )
                  : Icon(
                      widget.updateAvailable
                          ? M3EIcons.system_update_alt_rounded
                          : M3EIcons.update_rounded,
                    ),
              headline: l.checkForUpdates,
              supportingText: widget.checking
                  ? l.checkingForUpdates
                  : widget.updateAvailable
                  ? l.updateAvailable
                  : widget.checkError != null
                  ? l.updateCheckFailed
                  : widget.checkSucceeded
                  ? l.upToDate
                  : l.updateNotChecked,
              trailing: const Icon(M3EIcons.refresh_rounded),
              enabled: !widget.checking,
              onTap: widget.checking ? null : widget.onCheck,
            ),
            if (widget.onReceivePreReleasesChanged != null)
              DextopToggle(
                icon: M3EIcons.science_outlined,
                value: widget.receivePreReleases,
                onChanged: widget.onReceivePreReleasesChanged,
                title: inlineText(
                  Localizations.localeOf(context),
                  'uiReceivePreReleases',
                ),
                subtitle: inlineText(
                  Localizations.localeOf(context),
                  'uiReceivePreReleasesDescription',
                ),
              ),
          ],
        ),
        const SizedBox(height: 12),
        DextopGroup(
          children: [
            M3EListItem(
              leading: const Icon(M3EIcons.groups_outlined),
              headline: 'Credits & open source',
              supportingText:
                  'Authors, upstream project, game input mapper, and library licenses',
              trailing: const Icon(M3EIcons.chevron_right_rounded),
              onTap: () => Navigator.of(context).push(
                dextopRoute<void>(
                  _CreditsPage(
                    bridge: widget.bridge,
                    appVersion: displayVersion,
                  ),
                ),
              ),
            ),
            M3EListItem(
              leading: const Icon(M3EIcons.code_rounded),
              headline: currentLocalizations().uiGitHub,
              supportingText: 'github.com/varifocal/Vdex',
              trailing: const Icon(M3EIcons.open_in_new_rounded),
              onTap: () =>
                  widget.bridge.openUrl('https://github.com/varifocal/Vdex'),
            ),
            M3EListItem(
              leading: const Icon(M3EIcons.article_outlined),
              headline: currentLocalizations().diagnosticLog,
              supportingText: currentLocalizations().diagnosticLogDescription,
              trailing: const Icon(M3EIcons.chevron_right_rounded),
              onTap:
                  widget.onOpenDiagnosticLog ??
                  () => Navigator.of(context).push(
                    dextopRoute<void>(_DiagnosticLogPage(bridge: widget.bridge)),
                  ),
            ),
          ],
        ),
        const SizedBox(height: 12),
        DextopGroup(
          children: [
            M3EListItem(
              leading: const Icon(M3EIcons.science_outlined),
              headline: currentLocalizations().uiExperimentalFeatures,
              trailing: const Icon(M3EIcons.chevron_right_rounded),
              onTap: () => Navigator.of(context).push(
                dextopRoute<void>(
                  _ExperimentalFeaturesPage(
                    bridge: widget.bridge,
                    isRunning: widget.isRunning,
                    showSamsungSettings: widget.showSamsungSettings,
                    onOpenSamsungSettings: widget.onOpenSamsungSettings,
                    onChanged: widget.onExperimentalFeaturesChanged,
                  ),
                ),
              ),
            ),
          ],
        ),
      ],
    );
    return widget.embedded
        ? content
        : Scaffold(
            backgroundColor: colors.surface,
            appBar: M3EAppBar.top(
              automaticallyImplyLeading: true,
              titleText: l.appInfo,
            ),
            body: content,
          );
  }
}

class _CreditsPage extends StatelessWidget {
  const _CreditsPage({
    required this.bridge,
    required this.appVersion,
  });

  final NativeBridge bridge;
  final String appVersion;

  static const _authors = <(String, String, String, String)>[
    (
      'varifocal',
      'Creator & Maintainer — Desktop shell overhaul, Game Capture, native C++20 input & M3E redesign',
      'AGPL-3.0-or-later',
      'https://github.com/varifocal/Vdex',
    ),
    (
      'NarYuki (n4tsu)',
      'Original Upstream Author — Dextop virtual display architecture & core Shizuku runtime',
      'GPL-3.0 / AGPL-3.0',
      'https://github.com/n4tsu',
    ),
    (
      'KeySync & XtMapper',
      'Game Input & Touch Mapper inspiration — evdev mouse capture, crosshair aim & touch mapping concepts',
      'Open Source',
      'https://github.com/Xtr126/XtMapper',
    ),
  ];

  static const _dependencies = <(String, String, String)>[
    ('Flutter & Dart SDK', 'Cross-platform UI runtime & Material engine', 'BSD-3-Clause'),
    ('Jetpack Compose & Material 3 Expressive', 'androidx.compose.material3 — native Book desktop UI', 'Apache-2.0'),
    ('material_3_expressive & material_ui', 'Expressive M3 components & adaptive typography', 'MIT / Apache-2.0'),
    ('Shizuku API & Provider', 'dev.rikka.shizuku — non-root privileged Binder IPC', 'Apache-2.0'),
    ('LSPosed HiddenApiBypass', 'org.lsposed.hiddenapibypass — Android hidden API access', 'Apache-2.0'),
    ('AndroidX Window, AppCompat & Media3', 'Display windowing, compatibility & media muxer', 'Apache-2.0'),
    ('JmDNS', 'org.jmdns — zero-configuration LAN service discovery', 'Apache-2.0'),
    ('shared_preferences & intl', 'Persistent preferences and multi-locale formatting', 'BSD-3-Clause'),
    ('archive, file_picker & share_plus', 'Diagnostic bundle export & system share sheet', 'MIT / BSD-3-Clause'),
  ];

  @override
  Widget build(BuildContext context) {
    final l = AppLocalizations.of(context);
    final colors = Theme.of(context).colorScheme;
    final textTheme = Theme.of(context).textTheme;

    return Scaffold(
      backgroundColor: colors.surface,
      appBar: M3EAppBar.top(
        automaticallyImplyLeading: true,
        titleText: 'Credits & open source',
      ),
      body: Align(
        alignment: Alignment.topCenter,
        child: ConstrainedBox(
          constraints: const BoxConstraints(maxWidth: 820),
          child: ListView(
            padding: const EdgeInsets.fromLTRB(16, 12, 16, 36),
            children: [
              M3ECard(
                variant: M3ECardVariant.filled,
                color: colors.surfaceContainerLow,
                borderRadius: BorderRadius.circular(24),
                padding: const EdgeInsets.all(20),
                child: Row(
                  children: [
                    const VdexLogoMark(
                      size: 56,
                      badged: true,
                      borderRadius: 16,
                    ),
                    const SizedBox(width: 16),
                    Expanded(
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Text(
                            'Release $appVersion',
                            style: textTheme.titleMedium?.copyWith(
                              fontWeight: FontWeight.w700,
                            ),
                          ),
                          const SizedBox(height: 4),
                          Text(
                            'Free and open-source software licensed under GNU AGPL-3.0-or-later.',
                            style: textTheme.bodySmall?.copyWith(
                              color: colors.onSurfaceVariant,
                            ),
                          ),
                        ],
                      ),
                    ),
                  ],
                ),
              ),
              const DextopSection('Authors & Acknowledgements'),
              DextopGroup(
                color: colors.surfaceContainerLow,
                children: [
                  for (final (name, role, license, url) in _authors)
                    M3EListItem(
                      leading: const Icon(M3EIcons.person_outline_rounded),
                      headline: name,
                      supportingText: role,
                      supportingMaxLines: 3,
                      trailing: DextopStatusPill(
                        label: license,
                        containerColor: colors.secondaryContainer,
                        contentColor: colors.onSecondaryContainer,
                      ),
                      onTap: () => bridge.openUrl(url),
                    ),
                ],
              ),
              const DextopSection('Open Source Dependencies'),
              DextopGroup(
                color: colors.surfaceContainerLow,
                children: [
                  for (final (name, desc, license) in _dependencies)
                    M3EListItem(
                      leading: const Icon(M3EIcons.extension_outlined),
                      headline: name,
                      supportingText: desc,
                      supportingMaxLines: 2,
                      trailing: DextopStatusPill(
                        label: license,
                        containerColor: colors.surfaceContainerHighest,
                        contentColor: colors.onSurfaceVariant,
                      ),
                    ),
                ],
              ),
              const SizedBox(height: 16),
              M3EButton.tonal(
                size: M3EButtonSize.md,
                onPressed: () => showLicensePage(
                  context: context,
                  applicationName: '',
                  applicationVersion: appVersion,
                  applicationIcon: const VdexLogoMark(
                    size: 64,
                    badged: true,
                    borderRadius: 18,
                  ),
                ),
                icon: const Icon(M3EIcons.description_outlined),
                label: Text(l.licenses),
              ),
            ],
          ),
        ),
      ),
    );
  }
}

class _ExperimentalFeaturesPage extends StatelessWidget {
  const _ExperimentalFeaturesPage({
    required this.bridge,
    required this.isRunning,
    this.showSamsungSettings = true,
    this.onOpenSamsungSettings,
    this.onChanged,
  });

  final NativeBridge bridge;
  final bool isRunning;
  final bool showSamsungSettings;
  final VoidCallback? onOpenSamsungSettings;
  final VoidCallback? onChanged;

  @override
  Widget build(BuildContext context) => Scaffold(
    backgroundColor: Theme.of(context).colorScheme.surface,
    appBar: M3EAppBar.top(
      automaticallyImplyLeading: true,
      titleText: currentLocalizations().uiExperimentalFeatures,
    ),
    body: ListView(
      padding: const EdgeInsets.fromLTRB(16, 12, 16, 32),
      children: [
        DisplayEnvironmentSettingsCard(
          bridge: bridge,
          showConvenience: false,
        ),
        const SizedBox(height: 12),
        _GamepadExperimentalTile(isRunning: isRunning),
        const SizedBox(height: 12),
        _ForceLaptopModeExperimentalTile(isRunning: isRunning),
        if (showSamsungSettings) ...[
          const SizedBox(height: 12),
          _SamsungExperimentalSettingsTile(
            bridge: bridge,
            isRunning: isRunning,
            onOpenSettings: onOpenSamsungSettings,
          ),
        ],
      ],
    ),
  );
}

class _GamepadExperimentalTile extends StatefulWidget {
  const _GamepadExperimentalTile({required this.isRunning});

  final bool isRunning;

  @override
  State<_GamepadExperimentalTile> createState() =>
      _GamepadExperimentalTileState();
}

class _GamepadExperimentalTileState extends State<_GamepadExperimentalTile> {
  bool enabled = false;
  bool loading = true;

  @override
  void initState() {
    super.initState();
    _load();
  }

  Future<void> _load() async {
    final preferences = await SharedPreferences.getInstance();
    if (!mounted) return;
    setState(() {
      enabled = preferences.getBool('experimental_gamepad') ?? false;
      loading = false;
    });
  }

  Future<void> _update(bool value) async {
    final preferences = await SharedPreferences.getInstance();
    await preferences.setBool('experimental_gamepad', value);
    if (mounted) setState(() => enabled = value);
  }

  @override
  Widget build(BuildContext context) {
    final l = AppLocalizations.of(context);
    return DextopGroup(
      children: [
        DextopToggle(
          icon: M3EIcons.sports_esports_rounded,
          value: enabled,
          enabled: !loading && !widget.isRunning,
          onChanged: loading || widget.isRunning ? null : _update,
          title: l.experimentalGamepad,
          subtitle: l.experimentalGamepadDescription,
        ),
      ],
    );
  }
}

class _ForceLaptopModeExperimentalTile extends StatefulWidget {
  const _ForceLaptopModeExperimentalTile({required this.isRunning});

  final bool isRunning;

  @override
  State<_ForceLaptopModeExperimentalTile> createState() =>
      _ForceLaptopModeExperimentalTileState();
}

class _ForceLaptopModeExperimentalTileState
    extends State<_ForceLaptopModeExperimentalTile> {
  bool enabled = false;
  bool loading = true;

  @override
  void initState() {
    super.initState();
    _load();
  }

  Future<void> _load() async {
    final preferences = await SharedPreferences.getInstance();
    if (!mounted) return;
    setState(() {
      enabled = preferences.getBool('experimental_force_laptop_mode') ?? false;
      loading = false;
    });
  }

  Future<void> _update(bool value) async {
    final preferences = await SharedPreferences.getInstance();
    await preferences.setBool('experimental_force_laptop_mode', value);
    if (mounted) setState(() => enabled = value);
  }

  @override
  Widget build(BuildContext context) {
    final l = AppLocalizations.of(context);
    return DextopGroup(
      children: [
        DextopToggle(
          icon: M3EIcons.laptop_chromebook_rounded,
          value: enabled,
          enabled: !loading && !widget.isRunning,
          onChanged: loading || widget.isRunning ? null : _update,
          title: l.experimentalForceLaptopMode,
          subtitle: l.experimentalForceLaptopModeDescription,
        ),
      ],
    );
  }
}

class _AppInfoStatusRow {
  const _AppInfoStatusRow({
    required this.label,
    required this.value,
    required this.active,
  });

  final String label;
  final String value;
  final bool active;

  Widget buildRow(BuildContext context) {
    final colors = Theme.of(context).colorScheme;
    return DextopKeyValueRow(
      leading: Icon(
        active ? M3EIcons.check_circle_rounded : M3EIcons.cancel_outlined,
        size: 20,
        color: active ? colors.primary : colors.onSurfaceVariant,
      ),
      label: label,
      value: value,
      valueColor: active ? colors.onSurface : colors.onSurfaceVariant,
    );
  }
}

class _DiagnosticLogPage extends StatefulWidget {
  const _DiagnosticLogPage({required this.bridge, this.embedded = false});
  final NativeBridge bridge;
  final bool embedded;

  @override
  State<_DiagnosticLogPage> createState() => _DiagnosticLogPageState();
}

class _DiagnosticLogPageState extends State<_DiagnosticLogPage> {
  String report = '';
  bool loading = true;

  @override
  void initState() {
    super.initState();
    load();
  }

  Future<void> load() async {
    setState(() => loading = true);
    final value = await widget.bridge.diagnosticReport();
    if (mounted) {
      setState(() {
        report = value;
        loading = false;
      });
    }
  }

  Future<void> clear() async {
    await widget.bridge.clearDiagnosticLog();
    await load();
  }

  @override
  Widget build(BuildContext context) {
    final colors = Theme.of(context).colorScheme;
    final actions = <Widget>[
      M3EIconButton(
        variant: M3EIconButtonVariant.standard,
        tooltip: currentLocalizations().copyDiagnosticLog,
        onPressed: report.isEmpty
            ? null
            : () {
                Clipboard.setData(ClipboardData(text: report));
                M3ESnackbar.show(
                  context,
                  message: inlineText(Localizations.localeOf(context), 'uiCopied'),
                );
              },
        icon: const Icon(M3EIcons.copy_rounded),
      ),
      M3EIconButton(
        variant: M3EIconButtonVariant.standard,
        tooltip: currentLocalizations().shareDiagnosticLog,
        onPressed: loading ? null : widget.bridge.shareDiagnosticReport,
        icon: const Icon(M3EIcons.share_rounded),
      ),
      M3EIconButton(
        variant: M3EIconButtonVariant.standard,
        tooltip: currentLocalizations().clearDiagnosticLog,
        onPressed: loading ? null : clear,
        icon: const Icon(M3EIcons.delete_sweep_rounded),
      ),
    ];
    final body = loading
        ? const Center(
            child: M3ELoadingIndicator(
              variant: M3ELoadingIndicatorVariant.contained,
            ),
          )
        : M3ERefreshIndicator.contained(
            elevation: 0,
            onRefresh: load,
            child: ListView(
              padding: const EdgeInsets.all(16),
              children: [
                M3ECard(
                  variant: M3ECardVariant.filled,
                  borderRadius: BorderRadius.circular(20),
                  padding: const EdgeInsets.all(16),
                  child: SelectableText(
                    report,
                    style: const TextStyle(
                      fontFamily: 'monospace',
                      fontSize: 12,
                      height: 1.4,
                    ),
                  ),
                ),
              ],
            ),
          );
    if (!widget.embedded) {
      return Scaffold(
        backgroundColor: colors.surface,
        appBar: M3EAppBar.top(
          automaticallyImplyLeading: true,
          titleText: currentLocalizations().diagnosticLog,
          actions: actions,
        ),
        body: body,
      );
    }
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Align(
          alignment: Alignment.centerRight,
          child: Padding(
            padding: const EdgeInsets.fromLTRB(12, 4, 12, 4),
            child: Row(mainAxisSize: MainAxisSize.min, children: actions),
          ),
        ),
        const M3EDivider(),
        Expanded(child: body),
      ],
    );
  }
}

class _KeepAwakeTile extends StatefulWidget {
  const _KeepAwakeTile();

  @override
  State<_KeepAwakeTile> createState() => _KeepAwakeTileState();
}

class _KeepAwakeTileState extends State<_KeepAwakeTile> {
  var enabled = false;

  @override
  void initState() {
    super.initState();
    SharedPreferences.getInstance().then((preferences) {
      if (mounted) {
        setState(() {
          enabled = preferences.getBool('keep_awake_during_session') ?? true;
        });
      }
    });
  }

  Future<void> update(bool value) async {
    final preferences = await SharedPreferences.getInstance();
    await preferences.setBool('keep_awake_during_session', value);
    await NativeBridge.channel.invokeMethod('keepAwake', {'enabled': value});
    if (mounted) setState(() => enabled = value);
  }

  @override
  Widget build(BuildContext context) => DextopGroup(
    children: [
      DextopToggle(
        icon: M3EIcons.screen_lock_portrait_rounded,
        value: enabled,
        onChanged: update,
        title: currentLocalizations().uiDoNotSleepWhileRunningDextop,
        subtitle: currentLocalizations()
            .uiPreventsTheScreenFromTurningOffAutomatically,
      ),
    ],
  );
}

@pragma('vm:entry-point')
void overlayMain() {
  WidgetsFlutterBinding.ensureInitialized();
  runApp(const OverlayApp());
}
