part of 'main.dart';

extension _SettingsContent on _HomeScreenState {
  Widget settings() {
    final l = AppLocalizations.of(context);
    final wide = wideLayout;

    return LayoutBuilder(
      builder: (context, constraints) {
        final maxWidth = constraints.maxWidth;
        final twoColumn = maxWidth >= 820;
        final horizontalPad = maxWidth >= 960
            ? 28.0
            : maxWidth >= 680
            ? 22.0
            : 16.0;

        final leftColumn = <Widget>[
          _appearanceAndShellCard(l),
          const SizedBox(height: 16),
          _displayAndCastingCard(l),
        ];

        final rightColumn = <Widget>[
          _inputAndAppsCard(l),
          const SizedBox(height: 16),
          _systemAndDiagnosticsCard(l),
        ];

        return CustomScrollView(
          key: const ValueKey('settings'),
          slivers: [
            M3EAppBar.sliver(
              pinned: true,
              variant: wide
                  ? M3EAppBarVariant.small
                  : M3EAppBarVariant.largeFlexible,
              title: Row(
                mainAxisSize: MainAxisSize.min,
                children: [
                  VdexLogoMark(
                    size: wide ? 30 : 34,
                    badged: true,
                    borderRadius: 10,
                  ),
                  const SizedBox(width: 12),
                  Text(l.settings),
                ],
              ),
            ),
            SliverPadding(
              padding: EdgeInsets.fromLTRB(
                horizontalPad,
                wide ? 12 : 4,
                horizontalPad,
                32,
              ),
              sliver: SliverToBoxAdapter(
                child: Align(
                  alignment: Alignment.topCenter,
                  child: ConstrainedBox(
                    constraints: const BoxConstraints(maxWidth: 1160),
                    child: twoColumn
                        ? Row(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            children: [
                              Expanded(
                                child: Column(
                                  crossAxisAlignment:
                                      CrossAxisAlignment.stretch,
                                  children: leftColumn,
                                ),
                              ),
                              const SizedBox(width: 18),
                              Expanded(
                                child: Column(
                                  crossAxisAlignment:
                                      CrossAxisAlignment.stretch,
                                  children: rightColumn,
                                ),
                              ),
                            ],
                          )
                        : Column(
                            crossAxisAlignment: CrossAxisAlignment.stretch,
                            children: [
                              ...leftColumn,
                              const SizedBox(height: 16),
                              ...rightColumn,
                            ],
                          ),
                  ),
                ),
              ),
            ),
          ],
        );
      },
    );
  }

  Widget _settingsCard({
    required IconData icon,
    required String title,
    required List<Widget> children,
    Widget? trailing,
  }) {
    final colors = Theme.of(context).colorScheme;
    final textTheme = Theme.of(context).textTheme;
    return M3ECard(
      variant: M3ECardVariant.filled,
      color: colors.surfaceContainerLow,
      borderRadius: BorderRadius.circular(24),
      padding: const EdgeInsets.all(16),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Row(
            children: [
              Container(
                width: 36,
                height: 36,
                decoration: BoxDecoration(
                  color: colors.secondaryContainer,
                  borderRadius: BorderRadius.circular(12),
                ),
                child: Icon(icon, size: 19, color: colors.onSecondaryContainer),
              ),
              const SizedBox(width: 12),
              Expanded(
                child: Text(
                  title,
                  style: textTheme.titleMedium?.copyWith(
                    fontWeight: FontWeight.w600,
                    color: colors.onSurface,
                  ),
                ),
              ),
              if (trailing != null) trailing,
            ],
          ),
          const SizedBox(height: 12),
          DextopGroup(
            color: colors.surfaceContainer,
            children: children,
          ),
        ],
      ),
    );
  }

  Widget _appearanceAndShellCard(AppLocalizations l) {
    final isSystem = windowManager == 'system';
    return _settingsCard(
      icon: M3EIcons.palette_outlined,
      title: l.theme,
      children: [
        M3EListItem(
          leading: const Icon(M3EIcons.brightness_auto_rounded),
          headline: l.theme,
          trailing: ConstrainedBox(
            constraints: const BoxConstraints(maxWidth: 196),
            child: rootMyGalaxyThemeSwitch(l, compact: true),
          ),
        ),
        M3EListItem(
          enabled: !active,
          leading: const Icon(M3EIcons.space_dashboard_outlined),
          headline: l.windowManager,
          supportingText: _windowManagerLabel(l, windowManager),
          trailing: const Icon(M3EIcons.chevron_right_rounded),
          onTap: active
              ? null
              : () => _selectWindowManager(context, l, mutate),
        ),
        if (isSystem)
          M3EListItem(
            leading: const Icon(M3EIcons.desktop_windows_rounded),
            headline: 'Samsung DeX settings',
            supportingText:
                'Taskbar, freeform windows, and Samsung desktop behavior',
            trailing: const Icon(M3EIcons.chevron_right_rounded),
            onTap: () => Navigator.of(context).push(
              dextopRoute<void>(
                SamsungDesktopSettingsPage(bridge: bridge, isRunning: active),
              ),
            ),
          )
        else
          M3EListItem(
            leading: const Icon(M3EIcons.tune_rounded),
            headline: 'Desktop shell settings',
            supportingText: localText(
              context,
              'uiAppearanceTaskbarAndStartMenu',
            ),
            trailing: const Icon(M3EIcons.chevron_right_rounded),
            onTap: () => Navigator.of(context).push(
              dextopRoute<void>(BookSettingsPage(bridge: bridge)),
            ),
          ),
      ],
    );
  }

  Widget _displayAndCastingCard(AppLocalizations l) {
    return _settingsCard(
      icon: M3EIcons.monitor_rounded,
      title: l.display,
      children: [
        M3EListItem(
          leading: const Icon(M3EIcons.display_settings_outlined),
          headline: currentLocalizations().displaySettingsTitle,
          supportingText: currentLocalizations().displaySettingsSummary,
          supportingMaxLines: 2,
          trailing: const Icon(M3EIcons.chevron_right_rounded),
          onTap: () => Navigator.of(context).push(
            dextopRoute<void>(DisplaySettingsPage(bridge: bridge)),
          ),
        ),
        M3EListItem(
          enabled: !active,
          leading: const Icon(M3EIcons.account_tree_outlined),
          headline: l.mirrorBackend,
          supportingText: _mirrorBackendLabel(l, mirrorBackend),
          trailing: const Icon(M3EIcons.chevron_right_rounded),
          onTap: active
              ? null
              : () => _selectMirrorBackend(context, l, mutate),
        ),
        M3EListItem(
          leading: const Icon(M3EIcons.cast_rounded),
          headline: currentLocalizations().castMode,
          supportingText: castMode == 'receiver'
              ? currentLocalizations().castModeReceiver
              : currentLocalizations().castModeSimple,
          trailing: const Icon(M3EIcons.chevron_right_rounded),
          onTap: () => _selectCastMode(context, mutate),
        ),
        M3EListItem(
          leading: const Icon(M3EIcons.connected_tv_outlined),
          headline: 'Wireless Display (Miracast / Smart View)',
          supportingText: 'Connect to Miracast TVs and wireless monitors',
          trailing: const Icon(M3EIcons.chevron_right_rounded),
          onTap: () => const MethodChannel(
            'app.freedextop/display',
          ).invokeMethod<bool>('openWirelessDisplay'),
        ),
        DextopToggle(
          title: l.secureDisplay,
          subtitle: l.secureDisplayDescription,
          icon: M3EIcons.lock_rounded,
          value: secure,
          enabled: !active,
          onChanged: active
              ? null
              : (value) async {
                  final previous = secure;
                  mutate(() => secure = value);
                  try {
                    await setSecureDisplay(value);
                  } catch (_) {
                    mutate(() => secure = previous);
                    rethrow;
                  }
                },
        ),
        const _KeepAwakeTile(),
      ],
    );
  }

  Widget _inputAndAppsCard(AppLocalizations l) {
    return _settingsCard(
      icon: M3EIcons.mouse_outlined,
      title: currentLocalizations().uiInputAndGestures,
      children: [
        M3EListItem(
          leading: const Icon(M3EIcons.mouse_outlined),
          headline: l.mouseSettingsTitle,
          supportingText: l.mouseSettingsDescription,
          trailing: const Icon(M3EIcons.chevron_right_rounded),
          onTap: () => Navigator.of(context).push(
            dextopRoute<void>(
              MouseSettingsPage(bridge: bridge, isRunning: active),
            ),
          ),
        ),
        M3EListItem(
          leading: const Icon(M3EIcons.keyboard_alt_outlined),
          headline: l.keyboardSettingsTitle,
          supportingText: l.keyboardSettingsDescription,
          trailing: const Icon(M3EIcons.chevron_right_rounded),
          onTap: () => Navigator.of(context).push(
            dextopRoute<void>(KeyboardSettingsPage(isRunning: active)),
          ),
        ),
        M3EListItem(
          leading: const Icon(M3EIcons.gesture_rounded),
          headline: currentLocalizations().uiInputAndGestures,
          supportingText:
              currentLocalizations().uiTapPressAndHoldMultiFingerOperation,
          trailing: const Icon(M3EIcons.chevron_right_rounded),
          onTap: () => Navigator.of(context).push(
            dextopRoute<void>(
              DextopFeaturesPage(
                isRunning: active,
                category: 'interaction',
                onAddHomeShortcut: addHomeScreenShortcut,
              ),
            ),
          ),
        ),
        M3EListItem(
          leading: const Icon(M3EIcons.apps_outlined),
          headline: currentLocalizations().uiAppLauncherSettings,
          supportingText:
              currentLocalizations().uiManageLaunchedAppsAndConfigurations,
          trailing: const Icon(M3EIcons.chevron_right_rounded),
          onTap: () => Navigator.of(context).push(
            dextopRoute<void>(
              DextopFeaturesPage(
                isRunning: active,
                category: 'apps',
                launcherOnly: true,
              ),
            ),
          ),
        ),
      ],
    );
  }

  Widget _systemAndDiagnosticsCard(AppLocalizations l) {
    final deviceLabel = [
      manufacturer,
      model,
    ].where((e) => e.isNotEmpty).join(' ');
    final systemSummary = [
      if (androidVersion.isNotEmpty)
        '${currentLocalizations().uiAndroid} $androidVersion',
      if (desktopMode.isNotEmpty) desktopMode,
    ].join(' · ');

    return _settingsCard(
      icon: M3EIcons.devices_outlined,
      title: l.system,
      trailing: updateAvailable
          ? DextopStatusPill(
              label: l.updateAvailable,
              containerColor: Theme.of(context).colorScheme.primaryContainer,
              contentColor: Theme.of(context).colorScheme.onPrimaryContainer,
            )
          : null,
      children: [
        if (deviceLabel.isNotEmpty || systemSummary.isNotEmpty)
          M3EListItem(
            leading: const Icon(M3EIcons.smartphone_rounded),
            headline: deviceLabel.isNotEmpty ? deviceLabel : l.desktopMode,
            supportingText: systemSummary,
          ),
        M3EListItem(
          leading: const Icon(M3EIcons.accessibility_new_rounded),
          headline: l.accessibilitySettings,
          supportingText: l.accessibilityDescription,
          supportingMaxLines: 2,
          trailing: const Icon(M3EIcons.chevron_right_rounded),
          onTap: bridge.openAccessibility,
        ),
        M3EListItem(
          leading: const Icon(M3EIcons.monitor_heart_outlined),
          headline: currentLocalizations().uiConditionAndDiagnosis,
          supportingText: currentLocalizations().uiPerformanceCompatibility,
          trailing: const Icon(M3EIcons.chevron_right_rounded),
          onTap: () => Navigator.of(context).push(
            dextopRoute<void>(
              DextopFeaturesPage(isRunning: active, category: 'status'),
            ),
          ),
        ),
        M3EListItem(
          leading: const Icon(M3EIcons.fact_check_outlined),
          headline: currentLocalizations().deviceReport,
          supportingText: currentLocalizations().deviceReportDescription,
          trailing: const Icon(M3EIcons.chevron_right_rounded),
          onTap: () => Navigator.of(context).push(
            dextopRoute<void>(const DeviceReportPage()),
          ),
        ),
        M3EListItem(
          leading: const VdexLogoMark(size: 24, badged: true, borderRadius: 7),
          headline: l.appInfo,
          supportingText: appVersion.isEmpty ? '1.0-public' : appVersion,
          trailing: const Icon(M3EIcons.chevron_right_rounded),
          onTap: () => Navigator.of(context).push(
            dextopRoute<void>(
              AppInfoPage(
                bridge: bridge,
                appVersion: appVersion.isEmpty ? '1.0-public' : appVersion,
                updateAvailable: updateAvailable,
                checking: releaseChecking,
                checkSucceeded: releaseCheckSucceeded,
                checkError: releaseCheckError,
                onCheck: () => _checkForUpdates(manual: true),
                onShowUpdate: _showUpdateDialog,
                isRunning: active,
                showSamsungSettings: windowManager == 'system',
                onExperimentalFeaturesChanged: _loadHomeSelections,
                receivePreReleases: receivePreReleases,
                onReceivePreReleasesChanged: isPlayDistribution
                    ? null
                    : _setReceivePreReleases,
              ),
            ),
          ),
        ),
      ],
    );
  }

  String _windowManagerLabel(AppLocalizations l, String value) =>
      switch (value) {
        'dextop_native' => 'Book Native (Freeform)',
        'dextop_plasma' || 'dextop_plasma_v2' || 'dextop_book' => 'Book Desktop',
        _ => l.windowManagerSystem,
      };

  Future<void> _selectWindowManager(
    BuildContext routeContext,
    AppLocalizations l,
    StateSetter updateRoute,
  ) async {
    final selected = await M3EDialog.show<String>(
      routeContext,
      dialog: Builder(
        builder: (dialogContext) {
          final colors = Theme.of(dialogContext).colorScheme;
          return M3EDialog(
            icon: const Icon(M3EIcons.space_dashboard_outlined),
            title: l.windowManager,
            content: DextopGroup(
              color: colors.surfaceContainer,
              children: [
                DextopChoice<String>(
                  value: 'dextop_book',
                  groupValue: windowManager,
                  allowReselect: true,
                  title: 'Book Desktop',
                  subtitle: localText(
                    context,
                    'uiAMaterial3ExpressiveDesktopDateAndStatusOnTopADockAtTheBottomCentre',
                  ),
                  onChanged: (choice) => Navigator.pop(dialogContext, choice),
                ),
                DextopChoice<String>(
                  value: 'dextop_native',
                  groupValue: windowManager,
                  allowReselect: true,
                  title: 'Book Native (Freeform)',
                  subtitle:
                      'Native Android freeform windows with the Vdex Book dock, launcher, and quick settings overlay.',
                  onChanged: (choice) => Navigator.pop(dialogContext, choice),
                ),
                DextopChoice<String>(
                  value: 'system',
                  groupValue: windowManager,
                  allowReselect: true,
                  title: l.windowManagerSystem,
                  subtitle: l.windowManagerSystemDescription,
                  onChanged: (choice) => Navigator.pop(dialogContext, choice),
                ),
              ],
            ),
          );
        },
      ),
    );
    if (selected == null || selected == windowManager) return;
    updateRoute(() => windowManager = selected);
    await setWindowManager(selected);
    if (active && routeContext.mounted) {
      M3ESnackbar.show(routeContext, message: l.windowManagerAppliedLive);
    }
  }

  Future<void> _selectCastMode(
    BuildContext routeContext,
    StateSetter updateRoute,
  ) async {
    final selected = await M3EDialog.show<String>(
      routeContext,
      dialog: Builder(
        builder: (dialogContext) {
          final colors = Theme.of(dialogContext).colorScheme;
          return M3EDialog(
            icon: const Icon(M3EIcons.cast_rounded),
            title: currentLocalizations().castMode,
            content: DextopGroup(
              color: colors.surfaceContainer,
              children: [
                DextopChoice<String>(
                  value: 'simple',
                  groupValue: castMode,
                  allowReselect: true,
                  title: currentLocalizations().castModeSimple,
                  subtitle: currentLocalizations().castModeSimpleDescription,
                  onChanged: (choice) => Navigator.pop(dialogContext, choice),
                ),
                DextopChoice<String>(
                  value: 'receiver',
                  groupValue: castMode,
                  allowReselect: true,
                  title: currentLocalizations().castModeReceiver,
                  subtitle: currentLocalizations().castModeReceiverDescription,
                  onChanged: (choice) => Navigator.pop(dialogContext, choice),
                ),
              ],
            ),
          );
        },
      ),
    );
    if (selected == null || selected == castMode) return;
    updateRoute(() => castMode = selected);
    await setCastMode(selected);
  }

  String _mirrorBackendLabel(AppLocalizations l, String value) =>
      switch (value) {
        'window_manager' => l.mirrorBackendWindowManager,
        'surface_control' => l.mirrorBackendSurfaceControl,
        'virtual_display' => l.mirrorBackendVirtualDisplay,
        _ => l.mirrorBackendAuto,
      };

  Future<void> _selectMirrorBackend(
    BuildContext routeContext,
    AppLocalizations l,
    StateSetter updateRoute,
  ) async {
    final selected = await M3EDialog.show<String>(
      routeContext,
      dialog: Builder(
        builder: (dialogContext) {
          final colors = Theme.of(dialogContext).colorScheme;
          return M3EDialog(
            icon: const Icon(M3EIcons.account_tree_outlined),
            title: l.mirrorBackend,
            content: DextopGroup(
              color: colors.surfaceContainer,
              children: [
                for (final value in const [
                  'auto',
                  'window_manager',
                  'surface_control',
                  'virtual_display',
                ])
                  DextopChoice<String>(
                    value: value,
                    groupValue: mirrorBackend,
                    allowReselect: true,
                    title: _mirrorBackendLabel(l, value),
                    subtitle: value == 'auto'
                        ? l.mirrorBackendAutoDescription
                        : null,
                    onChanged: (choice) => Navigator.pop(dialogContext, choice),
                  ),
              ],
            ),
          );
        },
      ),
    );
    if (selected == null || selected == mirrorBackend) return;
    updateRoute(() => mirrorBackend = selected);
    await setMirrorBackend(selected);
  }

  Widget rootMyGalaxyThemeSwitch(AppLocalizations l, {bool compact = false}) {
    if (compact) {
      final colors = Theme.of(context).colorScheme;
      final modes = [
        (ThemeMode.system, l.system),
        (ThemeMode.light, l.light),
        (ThemeMode.dark, l.dark),
      ];
      return DecoratedBox(
        decoration: ShapeDecoration(
          color: colors.surfaceContainerHigh,
          shape: const StadiumBorder(),
        ),
        child: Padding(
          padding: const EdgeInsets.all(3),
          child: Row(
            children: [
              for (final (mode, label) in modes)
                Expanded(
                  child: Material(
                    color: widget.themeMode == mode
                        ? colors.secondaryContainer
                        : Colors.transparent,
                    shape: const StadiumBorder(),
                    clipBehavior: Clip.antiAlias,
                    child: InkWell(
                      onTap: () => widget.onThemeModeChanged(mode),
                      child: Padding(
                        padding: const EdgeInsets.symmetric(
                          horizontal: 6,
                          vertical: 8,
                        ),
                        child: FittedBox(
                          fit: BoxFit.scaleDown,
                          child: Text(
                            label,
                            maxLines: 1,
                            style: Theme.of(context).textTheme.labelMedium
                                ?.copyWith(
                                  color: widget.themeMode == mode
                                      ? colors.onSecondaryContainer
                                      : colors.onSurfaceVariant,
                                  fontWeight: widget.themeMode == mode
                                      ? FontWeight.w700
                                      : FontWeight.w500,
                                ),
                          ),
                        ),
                      ),
                    ),
                  ),
                ),
            ],
          ),
        ),
      );
    }
    return DextopChoiceGroup<ThemeMode>(
      choices: [
        (ThemeMode.system, l.system, M3EIcons.brightness_auto_rounded),
        (ThemeMode.light, l.light, M3EIcons.light_mode_rounded),
        (ThemeMode.dark, l.dark, M3EIcons.dark_mode_rounded),
      ],
      selected: widget.themeMode,
      onSelected: widget.onThemeModeChanged,
    );
  }

  Widget errorPanel() {
    final colors = Theme.of(context).colorScheme;
    return M3ECard(
      variant: M3ECardVariant.filled,
      color: colors.errorContainer,
      borderRadius: BorderRadius.circular(20),
      padding: const EdgeInsets.all(16),
      child: Row(
        children: [
          Icon(M3EIcons.error_rounded, color: colors.onErrorContainer),
          const SizedBox(width: 14),
          Expanded(
            child: Text(
              error!,
              style: TextStyle(color: colors.onErrorContainer),
            ),
          ),
        ],
      ),
    );
  }
}

class MouseSettingsPage extends StatefulWidget {
  const MouseSettingsPage({
    required this.bridge,
    required this.isRunning,
    this.embedded = false,
    super.key,
  });

  final NativeBridge bridge;
  final bool isRunning;
  final bool embedded;

  @override
  State<MouseSettingsPage> createState() => _MouseSettingsPageState();
}

class _MouseSettingsPageState extends State<MouseSettingsPage> {
  SharedPreferences? prefs;
  var loading = true;
  var naturalScroll = true;
  var pointerHapticsEnabled = true;
  var pointerHapticsStrength = 70;

  @override
  void initState() {
    super.initState();
    _load();
  }

  Future<void> _load() async {
    final store = await SharedPreferences.getInstance();
    if (!mounted) return;
    setState(() {
      prefs = store;
      naturalScroll = store.getBool('virtual_mouse_natural_scroll') ?? true;
      pointerHapticsEnabled = store.getBool('pointer_haptics_enabled') ?? true;
      pointerHapticsStrength = (store.getInt('pointer_haptics_strength') ?? 70)
          .clamp(1, 100);
      loading = false;
    });
  }

  void _setNaturalScroll(bool value) {
    setState(() => naturalScroll = value);
    unawaited(prefs?.setBool('virtual_mouse_natural_scroll', value));
  }

  void _setPointerHapticsEnabled(bool value) {
    setState(() => pointerHapticsEnabled = value);
    unawaited(prefs?.setBool('pointer_haptics_enabled', value));
  }

  void _setPointerHapticsStrength(double value) {
    final strength = value.round().clamp(1, 100);
    setState(() => pointerHapticsStrength = strength);
    unawaited(prefs?.setInt('pointer_haptics_strength', strength));
  }

  Future<void> _pickScrollDirection(
    AppLocalizations l,
    Map<bool, String> options,
  ) async {
    final selected = await M3EDialog.show<bool>(
      context,
      dialog: Builder(
        builder: (dialogContext) {
          final colors = Theme.of(dialogContext).colorScheme;
          return M3EDialog(
            icon: const Icon(M3EIcons.swap_vert_rounded),
            title: l.virtualMouseScrollDirection,
            content: DextopGroup(
              color: colors.surfaceContainer,
              children: [
                for (final entry in options.entries)
                  DextopChoice<bool>(
                    value: entry.key,
                    groupValue: naturalScroll,
                    allowReselect: true,
                    title: entry.value,
                    onChanged: (next) => Navigator.pop(dialogContext, next),
                  ),
              ],
            ),
          );
        },
      ),
    );
    if (selected != null && selected != naturalScroll) {
      _setNaturalScroll(selected);
    }
  }

  @override
  Widget build(BuildContext context) {
    final l = AppLocalizations.of(context);
    final colors = Theme.of(context).colorScheme;
    final scrollOptions = {
      true: l.virtualMouseNaturalScroll,
      false: l.virtualMouseStandardScroll,
    };
    final content = ListView(
      padding: const EdgeInsets.fromLTRB(16, 12, 16, 32),
      children: [
        DextopGroup(
          children: [
            M3EListItem(
              leading: const Icon(M3EIcons.swap_vert_rounded),
              headline: l.virtualMouseScrollDirection,
              enabled: !loading,
              trailing: DextopDropdownButton(
                label: scrollOptions[naturalScroll] ?? '',
                enabled: !loading,
                onPressed: loading
                    ? null
                    : () => _pickScrollDirection(l, scrollOptions),
              ),
              onTap: loading
                  ? null
                  : () => _pickScrollDirection(l, scrollOptions),
            ),
            DextopToggle(
              icon: M3EIcons.vibration_rounded,
              value: pointerHapticsEnabled,
              enabled: !loading,
              onChanged: loading ? null : _setPointerHapticsEnabled,
              title: l.pointerHaptics,
              subtitle: l.pointerHapticsDescription,
            ),
          ],
        ),
        if (pointerHapticsEnabled) ...[
          const SizedBox(height: 12),
          DextopSliderTile(
            icon: M3EIcons.tune_rounded,
            title: l.hapticsStrength,
            valueLabel: '$pointerHapticsStrength%',
            value: pointerHapticsStrength.toDouble(),
            min: 1,
            max: 100,
            divisions: 99,
            onChanged: loading
                ? null
                : (value) =>
                    setState(() => pointerHapticsStrength = value.round()),
            onChangeEnd: loading ? null : _setPointerHapticsStrength,
          ),
        ],
      ],
    );
    if (widget.embedded) return content;
    return Scaffold(
      backgroundColor: colors.surface,
      appBar: M3EAppBar.top(
        automaticallyImplyLeading: true,
        titleText: l.mouseSettingsTitle,
      ),
      body: content,
    );
  }
}
