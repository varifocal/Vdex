part of 'main.dart';

extension _HomeContent on _HomeScreenState {
  Widget overview() {
    final wide = wideLayout;
    final actions = [
      M3EIconButton(
        variant: M3EIconButtonVariant.standard,
        onPressed: refresh,
        icon: const Icon(M3EIcons.refresh_rounded),
      ),
      const SizedBox(width: 8),
    ];

    return LayoutBuilder(
      builder: (context, constraints) {
        final maxWidth = constraints.maxWidth;
        final twoColumn = maxWidth >= 820;
        final heroHorizontal = maxWidth >= 740;
        final horizontalPad = maxWidth >= 960
            ? 28.0
            : maxWidth >= 680
            ? 22.0
            : 16.0;

        final showRecovery = !active &&
            !autoActive &&
            !stopping &&
            recovery['recoverable'] == true;
        final showShizukuBanner = !loading &&
            !(secureSettingsGranted && shizukuRunning && shizukuGranted);

        final leftColumn = <Widget>[
          _displayCard(),
          if (vdexDisplayUnlocked) ...[
            const SizedBox(height: 16),
            workspacePanel(),
          ],
          if (error != null) ...[
            const SizedBox(height: 16),
            errorPanel(),
          ],
        ];

        final rightColumn = <Widget>[
          if (vdexDisplayUnlocked)
            const VdexDisplayCard()
          else
            workspacePanel(),
        ];

        return CustomScrollView(
          key: const ValueKey('overview'),
          slivers: [
            if (wide)
              M3EAppBar.sliver(
                pinned: true,
                variant: M3EAppBarVariant.small,
                title: const VdexLogoMark(
                  size: 32,
                  badged: true,
                  borderRadius: 10,
                ),
                actions: actions,
              )
            else
              M3EAppBar.sliver(
                pinned: true,
                variant: M3EAppBarVariant.largeFlexible,
                title: const VdexLogoMark(
                  size: 38,
                  badged: true,
                  borderRadius: 12,
                ),
                actions: actions,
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
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.stretch,
                      children: [
                        heroPanel(horizontal: heroHorizontal),
                        if (showShizukuBanner) ...[
                          const SizedBox(height: 14),
                          shizukuPanel(),
                        ],
                        if (showRecovery) ...[
                          const SizedBox(height: 14),
                          recoveryPanel(),
                        ],
                        const SizedBox(height: 18),
                        if (twoColumn)
                          Row(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            children: [
                              Expanded(
                                flex: 11,
                                child: Column(
                                  crossAxisAlignment:
                                      CrossAxisAlignment.stretch,
                                  children: leftColumn,
                                ),
                              ),
                              const SizedBox(width: 18),
                              Expanded(
                                flex: 10,
                                child: Column(
                                  crossAxisAlignment:
                                      CrossAxisAlignment.stretch,
                                  children: rightColumn,
                                ),
                              ),
                            ],
                          )
                        else ...[
                          ...leftColumn,
                          const SizedBox(height: 16),
                          ...rightColumn,
                        ],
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

  Widget _displayCard() {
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
                child: Icon(
                  M3EIcons.monitor_rounded,
                  size: 19,
                  color: colors.onSecondaryContainer,
                ),
              ),
              const SizedBox(width: 12),
              Expanded(
                child: Text(
                  currentLocalizations().display,
                  style: textTheme.titleMedium?.copyWith(
                    fontWeight: FontWeight.w600,
                    color: colors.onSurface,
                  ),
                ),
              ),
              if (workspaceMagnificationPercent != 100)
                DextopStatusPill(
                  label: '$workspaceMagnificationPercent%',
                  containerColor: colors.primaryContainer,
                  contentColor: colors.onPrimaryContainer,
                ),
            ],
          ),
          const SizedBox(height: 12),
          profileGrid(),
          const SizedBox(height: 10),
          orientationControl(),
        ],
      ),
    );
  }

  Widget heroPanel({bool horizontal = false}) {
    final colors = Theme.of(context).colorScheme;
    final textTheme = Theme.of(context).textTheme;
    final ready = secureSettingsGranted && shizukuRunning && shizukuGranted;
    final hasExistingSession =
        !active && !autoActive && !stopping && recovery['recoverable'] == true;
    final needsAndroidRepair =
        !active && !autoActive && androidRepair['required'] == true;
    final showRepairResult = !active && !autoActive && androidRepairCompleted;
    final autoOnly = autoActive && !active;
    final autoPlus = autoActive && active;
    final pointerDegraded = active && inputDegraded && !stopping && !loading;

    final statusTitle = stopping
        ? currentLocalizations().uiDextopStopping
        : loading
        ? currentLocalizations().uiChecking
        : autoPlus
        ? currentLocalizations().uiRunningAutoPlus.replaceFirst(
            'Auto+',
            autoMode.isEmpty ? 'Auto+' : 'Auto+/$autoMode',
          )
        : autoOnly
        ? currentLocalizations().uiRunningAuto.replaceFirst(
            'Auto',
            autoMode.isEmpty ? 'Auto' : 'Auto/$autoMode',
          )
        : pointerDegraded
        ? currentLocalizations().uiRunningVirtualPointerStopped
        : active
        ? currentLocalizations().running
        : needsAndroidRepair
        ? currentLocalizations().uiAbnormalSessionWarning
        : showRepairResult
        ? currentLocalizations().uiTerminationProcessingCompletedSuccessfully
        : hasExistingSession
        ? currentLocalizations().uiThereIsAnExistingSession
        : ready
        ? 'Ready to launch'
        : currentLocalizations().uiPreparationIsRequired;

    final isWarning = pointerDegraded ||
        needsAndroidRepair ||
        (!ready && !loading && !hasExistingSession && !showRepairResult);
    final isRunning = active || autoActive;

    final gradientColors = isWarning
        ? [
            colors.errorContainer.withValues(alpha: 0.52),
            colors.surfaceContainerLow,
          ]
        : isRunning
        ? [
            colors.primaryContainer.withValues(alpha: 0.72),
            colors.secondaryContainer.withValues(alpha: 0.48),
          ]
        : [
            colors.surfaceContainerHigh.withValues(alpha: 0.85),
            colors.surfaceContainerLow,
          ];

    final badgeBg = isWarning
        ? colors.errorContainer
        : isRunning || ready || showRepairResult
        ? colors.primaryContainer
        : colors.surfaceContainerHighest;

    final statusIcon = stopping || loading
        ? M3EIcons.hourglass_top_rounded
        : needsAndroidRepair || pointerDegraded
        ? M3EIcons.warning_amber_rounded
        : showRepairResult
        ? M3EIcons.check_circle_rounded
        : hasExistingSession
        ? M3EIcons.history_rounded
        : isRunning || ready
        ? M3EIcons.check_circle_rounded
        : M3EIcons.error_outline_rounded;

    final statusIconColor = stopping || loading
        ? colors.onSurfaceVariant
        : isWarning
        ? colors.error
        : isRunning || ready || showRepairResult
        ? colors.onPrimaryContainer
        : colors.onSurfaceVariant;

    final shellLabel = windowManager == 'dextop_book' ? 'Vdex Book' : 'Desktop';
    final orientLabel = switch (orientationMode) {
      _HomeOrientationMode.automatic => AppLocalizations.of(context).automaticResolution,
      _HomeOrientationMode.landscape => AppLocalizations.of(context).landscape,
      _HomeOrientationMode.portrait => AppLocalizations.of(context).portrait,
    };

    final primaryAction = M3EButton.filled(
      size: M3EButtonSize.md,
      decoration: needsAndroidRepair
          ? dextopButtonColors(
              background: colors.tertiaryContainer,
              foreground: colors.onTertiaryContainer,
            )
          : active || autoOnly
          ? dextopButtonColors(
              background: colors.error,
              foreground: colors.onError,
            )
          : null,
      onPressed: stopping
          ? null
          : needsAndroidRepair
          ? () async {
              mutate(() => loading = true);
              await bridge.repairAndroid();
              if (!mounted) return;
              mutate(() {
                loading = false;
                androidRepairCompleted = true;
                androidRepair = {'required': false};
                recovery = {'recoverable': false};
              });
            }
          : showRepairResult
          ? bridge.restartApp
          : autoOnly
          ? bridge.stopAuto
          : loading || stopping || hasExistingSession
          ? null
          : !active && !ready
          ? connect
          : toggleDisplay,
      icon: stopping || loading
          ? const SizedBox.square(
              dimension: 24,
              child: M3ELoadingIndicator(size: 24),
            )
          : Icon(
              needsAndroidRepair
                  ? M3EIcons.build_rounded
                  : showRepairResult
                  ? M3EIcons.restart_alt_rounded
                  : autoOnly || active
                  ? M3EIcons.stop_rounded
                  : M3EIcons.play_arrow_rounded,
              size: 20,
            ),
      label: Text(
        stopping
            ? currentLocalizations().uiDextopStopping
            : needsAndroidRepair
            ? currentLocalizations().uiRestorePrivileges
            : showRepairResult
            ? currentLocalizations().uiRestartTheApp
            : autoOnly
            ? currentLocalizations().uiStopAndroidAuto
            : active
            ? currentLocalizations().stop
            : currentLocalizations().uiStart,
      ),
    );

    final statusHeader = Row(
      crossAxisAlignment: CrossAxisAlignment.center,
      children: [
        Container(
          width: 48,
          height: 48,
          decoration: BoxDecoration(
            color: badgeBg,
            borderRadius: BorderRadius.circular(16),
          ),
          child: Center(
            child: Icon(statusIcon, size: 26, color: statusIconColor),
          ),
        ),
        const SizedBox(width: 14),
        Expanded(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(
                statusTitle,
                softWrap: true,
                style: textTheme.headlineSmall?.copyWith(
                  fontWeight: FontWeight.w700,
                  height: 1.15,
                  color: colors.onSurface,
                ),
              ),
              const SizedBox(height: 6),
              Wrap(
                spacing: 6,
                runSpacing: 6,
                children: [
                  _heroMetaChip(
                    context,
                    icon: M3EIcons.desktop_windows_rounded,
                    label: shellLabel,
                  ),
                  _heroMetaChip(
                    context,
                    icon: M3EIcons.aspect_ratio_rounded,
                    label: '${profile.width}×${profile.height}',
                  ),
                  _heroMetaChip(
                    context,
                    icon: M3EIcons.screen_rotation_rounded,
                    label: orientLabel,
                  ),
                ],
              ),
            ],
          ),
        ),
      ],
    );

    return Container(
      decoration: BoxDecoration(
        gradient: LinearGradient(
          begin: Alignment.topLeft,
          end: Alignment.bottomRight,
          colors: gradientColors,
        ),
        borderRadius: BorderRadius.circular(28),
        border: Border.all(
          color: isWarning
              ? colors.error.withValues(alpha: 0.25)
              : isRunning
              ? colors.primary.withValues(alpha: 0.28)
              : colors.outlineVariant.withValues(alpha: 0.45),
        ),
      ),
      padding: const EdgeInsets.all(20),
      child: horizontal && !autoOnly
          ? Row(
              crossAxisAlignment: CrossAxisAlignment.center,
              children: [
                Expanded(child: statusHeader),
                const SizedBox(width: 20),
                ConstrainedBox(
                  constraints: const BoxConstraints(minWidth: 164),
                  child: primaryAction,
                ),
              ],
            )
          : Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                statusHeader,
                const SizedBox(height: 18),
                if (autoOnly) ...[
                  M3EButton.tonal(
                    size: M3EButtonSize.md,
                    onPressed: null,
                    enabled: false,
                    icon: const Icon(M3EIcons.phone_android_rounded, size: 20),
                    label: Text(currentLocalizations().uiStartPhoneDextop),
                  ),
                  const SizedBox(height: 10),
                ],
                primaryAction,
              ],
            ),
    );
  }

  Widget _heroMetaChip(
    BuildContext context, {
    required IconData icon,
    required String label,
  }) {
    final colors = Theme.of(context).colorScheme;
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 9, vertical: 4),
      decoration: BoxDecoration(
        color: colors.surface.withValues(alpha: 0.65),
        borderRadius: BorderRadius.circular(10),
      ),
      child: Row(
        mainAxisSize: MainAxisSize.min,
        children: [
          Icon(icon, size: 13, color: colors.onSurfaceVariant),
          const SizedBox(width: 5),
          Text(
            label,
            style: Theme.of(context).textTheme.labelSmall?.copyWith(
              color: colors.onSurface,
              fontWeight: FontWeight.w500,
            ),
          ),
        ],
      ),
    );
  }

  Widget recoveryPanel() {
    final width = recovery['width'] as int? ?? profile.width;
    final height = recovery['height'] as int? ?? profile.height;
    final density = recovery['density'] as int? ?? profile.density;
    final colors = Theme.of(context).colorScheme;
    return M3ECard(
      variant: M3ECardVariant.elevated,
      borderRadius: BorderRadius.circular(24),
      padding: const EdgeInsets.fromLTRB(18, 16, 18, 16),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            crossAxisAlignment: CrossAxisAlignment.center,
            children: [
              Icon(M3EIcons.restore_rounded, color: colors.primary),
              const SizedBox(width: 12),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      recovery['phase'] == 'running' ||
                              recovery['phase'] == 'paused'
                          ? currentLocalizations().uiDextopCanBeRestarted
                          : currentLocalizations()
                                .uiYouCanRestoreYourPreviousSession,
                      style: Theme.of(context).textTheme.titleMedium,
                    ),
                    const SizedBox(height: 2),
                    Text(
                      '$width × $height / $density dpi',
                      style: Theme.of(context).textTheme.bodyMedium
                          ?.copyWith(color: colors.onSurfaceVariant),
                    ),
                  ],
                ),
              ),
            ],
          ),
          const SizedBox(height: 14),
          Row(
            children: [
              Expanded(
                child: M3EButton.tonal(
                  size: M3EButtonSize.sm,
                  onPressed: () async {
                    final recovered = DisplayProfile(
                      currentLocalizations().uiRecoverySession,
                      '$density dpi',
                      width,
                      height,
                      density,
                      M3EIcons.restore_rounded,
                      id: 'recovery',
                    );
                    final resumeProfile = profile.isDevice
                        ? profile
                        : recovered;
                    mutate(() => loading = true);
                    await bridge.start(
                      resumeProfile,
                      resolveHomePortrait(),
                      secure,
                      decorations: effectiveDecorations,
                      workspaceMagnificationPercent:
                          workspaceMagnificationPercent,
                      magnifyWindowsWithDisplay: magnifyWindowsWithDisplay,
                    );
                    await Future<void>.delayed(
                      const Duration(milliseconds: 350),
                    );
                    await refresh();
                  },
                  child: Text(currentLocalizations().uiRestart),
                ),
              ),
              const SizedBox(width: 8),
              Expanded(
                child: M3EButton.text(
                  size: M3EButtonSize.sm,
                  onPressed: () async {
                    await bridge.clearRecovery();
                    await refresh();
                  },
                  child: Text(currentLocalizations().uiDestruction),
                ),
              ),
            ],
          ),
        ],
      ),
    );
  }

  Widget workspacePanel() {
    void openApps() => Navigator.of(context)
        .push(
          dextopRoute<void>(
            DextopFeaturesPage(
              isRunning: active,
              category: 'apps',
              ensureDesktopRunning: ensureDesktopRunning,
            ),
          ),
        )
        .then((_) => loadHomeWorkspaces());
    final colors = Theme.of(context).colorScheme;
    final textTheme = Theme.of(context).textTheme;

    Widget actionTile({
      required IconData icon,
      required String title,
      required String subtitle,
      required VoidCallback onTap,
      Widget? trailing,
      bool highlighted = false,
    }) {
      return Material(
        color: highlighted
            ? colors.primaryContainer.withValues(alpha: 0.55)
            : colors.surfaceContainerLow,
        borderRadius: BorderRadius.circular(22),
        clipBehavior: Clip.antiAlias,
        child: InkWell(
          onTap: onTap,
          child: Padding(
            padding: const EdgeInsets.all(16),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Row(
                  children: [
                    Container(
                      width: 38,
                      height: 38,
                      decoration: BoxDecoration(
                        color: highlighted
                            ? colors.primary
                            : colors.surfaceContainerHigh,
                        borderRadius: BorderRadius.circular(12),
                      ),
                      child: Icon(
                        icon,
                        size: 20,
                        color: highlighted
                            ? colors.onPrimary
                            : colors.primary,
                      ),
                    ),
                    const Spacer(),
                    if (trailing != null) trailing,
                  ],
                ),
                const SizedBox(height: 12),
                Text(
                  title,
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: textTheme.titleMedium?.copyWith(
                    fontWeight: FontWeight.w600,
                    color: colors.onSurface,
                  ),
                ),
                const SizedBox(height: 2),
                Text(
                  subtitle,
                  maxLines: 2,
                  overflow: TextOverflow.ellipsis,
                  style: textTheme.bodySmall?.copyWith(
                    color: colors.onSurfaceVariant,
                  ),
                ),
              ],
            ),
          ),
        ),
      );
    }

    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Row(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Expanded(
              child: actionTile(
                icon: M3EIcons.apps_rounded,
                title: currentLocalizations().uiAppLauncher,
                subtitle: currentLocalizations().uiOpenAppOnDesktop,
                onTap: openApps,
                trailing: Icon(
                  M3EIcons.arrow_forward_rounded,
                  size: 18,
                  color: colors.onSurfaceVariant,
                ),
              ),
            ),
            const SizedBox(width: 12),
            Expanded(
              child: actionTile(
                icon: M3EIcons.space_dashboard_rounded,
                title: currentLocalizations().uiWorkSpace,
                subtitle: homeWorkspaces.isEmpty
                    ? currentLocalizations().uiOpenASavedAppConfiguration
                    : '${homeWorkspaces.length} saved',
                highlighted: workspaceExpanded,
                onTap: () =>
                    mutate(() => workspaceExpanded = !workspaceExpanded),
                trailing: AnimatedRotation(
                  turns: workspaceExpanded ? .5 : 0,
                  duration: const Duration(milliseconds: 220),
                  child: Icon(
                    M3EIcons.expand_more_rounded,
                    size: 20,
                    color: colors.onSurfaceVariant,
                  ),
                ),
              ),
            ),
          ],
        ),
        AnimatedSize(
          duration: const Duration(milliseconds: 260),
          curve: Curves.easeInOutCubic,
          alignment: Alignment.topCenter,
          child: workspaceExpanded
              ? Padding(
                  padding: const EdgeInsets.only(top: 10),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.stretch,
                    children: [
                      if (homeAppsLoading)
                        const Padding(
                          padding: EdgeInsets.fromLTRB(4, 2, 4, 8),
                          child: M3EProgressIndicator.linearWavy(),
                        ),
                      if (homeWorkspaces.isEmpty)
                        DextopGroup(
                          color: colors.surfaceContainer,
                          children: [
                            M3EListItem(
                              headline:
                                  currentLocalizations().uiNoSavedWorkspaces,
                            ),
                          ],
                        )
                      else
                        DextopGroup(
                          color: colors.surfaceContainer,
                          children: [
                            for (final workspace in homeWorkspaces)
                              DextopWorkspaceRow(
                                name: '${workspace['name']}',
                                icons: [
                                  for (final pkg
                                      in (workspace['apps'] as List)
                                          .cast<String>())
                                    workspaceAppIcon(pkg),
                                ],
                                onTap: () => launchHomeWorkspace(workspace),
                              ),
                          ],
                        ),
                    ],
                  ),
                )
              : const SizedBox.shrink(),
        ),
      ],
    );
  }

  /// A workspace's apps as their icons, so they can be told apart at a glance.
  Widget workspaceAppIcon(String packageName) {
    final label = '${homeApps[packageName]?['label'] ?? packageName}';
    final bytes = homeApps[packageName]?['icon'];
    if (bytes is Uint8List) {
      return M3ETooltip(
        message: label,
        child: ClipRRect(
          borderRadius: BorderRadius.circular(8),
          child: Image.memory(bytes, width: 30, height: 30),
        ),
      );
    }
    if (homeAppsLoading) {
      return const SizedBox.square(
        dimension: 30,
        child: Padding(
          padding: EdgeInsets.all(5),
          child: M3ELoadingIndicator(),
        ),
      );
    }
    return M3ETooltip(
      message: label,
      child: const Icon(M3EIcons.android_rounded, size: 30),
    );
  }

  String get privilegeConnectionLabel {
    final embedded = privilegeProvider == 'embedded';
    return embedded && embeddedReconnecting
        ? currentLocalizations().uiCheckingShizukuConnection.replaceAll(
            'Shizuku',
            privilegeProviderName,
          )
        : embedded
        ? AppLocalizations.of(context).setupEmbeddedPairAndStart
        : !shizukuInstalled
        ? currentLocalizations().uiInstallShizuku.replaceAll(
            'Shizuku',
            privilegeProviderName,
          )
        : !shizukuRunning
        ? currentLocalizations().uiCheckingShizukuConnection.replaceAll(
            'Shizuku',
            privilegeProviderName,
          )
        : currentLocalizations().uiAllowShizukuPermissions.replaceAll(
            'Shizuku',
            privilegeProviderName,
          );
  }

  Widget shizukuPanel() {
    final colors = Theme.of(context).colorScheme;
    final embedded = privilegeProvider == 'embedded';
    return DextopGroup(
      color: colors.errorContainer.withValues(alpha: 0.55),
      children: [
        M3EListItem(
          leading: Icon(
            embedded
                ? M3EIcons.wifi_tethering_rounded
                : M3EIcons.warning_amber_rounded,
            color: colors.error,
          ),
          headline: privilegeConnectionLabel,
          // While a stored pairing reconnects, tapping would only open the setup again.
          onTap: embedded && embeddedReconnecting ? null : connect,
        ),
      ],
    );
  }
}
