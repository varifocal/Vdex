part of 'main.dart';

class KeyboardSettingsPage extends StatefulWidget {
  const KeyboardSettingsPage({
    super.key,
    this.embedded = false,
    this.isRunning = false,
  });

  final bool embedded;
  final bool isRunning;

  @override
  State<KeyboardSettingsPage> createState() => _KeyboardSettingsPageState();
}

class _KeyboardSettingsPageState extends State<KeyboardSettingsPage> {
  static const _hapticsEnabledKey = 'laptop_keyboard_haptics_enabled';
  static const _hapticsStrengthKey = 'laptop_keyboard_haptics_strength';

  bool _hapticsEnabled = true;
  int _hapticsStrength = 70;

  @override
  void initState() {
    super.initState();
    _load();
  }

  Future<void> _load() async {
    final prefs = await SharedPreferences.getInstance();
    if (!mounted) return;
    setState(() {
      _hapticsEnabled = prefs.getBool(_hapticsEnabledKey) ?? true;
      _hapticsStrength = (prefs.getInt(_hapticsStrengthKey) ?? 70).clamp(1, 100);
    });
  }

  Future<void> _setHapticsEnabled(bool value) async {
    final prefs = await SharedPreferences.getInstance();
    await prefs.setBool(_hapticsEnabledKey, value);
    if (mounted) setState(() => _hapticsEnabled = value);
  }

  Future<void> _setHapticsStrength(double value) async {
    final strength = value.round().clamp(1, 100);
    setState(() => _hapticsStrength = strength);
    final prefs = await SharedPreferences.getInstance();
    await prefs.setInt(_hapticsStrengthKey, strength);
  }

  @override
  Widget build(BuildContext context) {
    final l = AppLocalizations.of(context);
    final colors = Theme.of(context).colorScheme;
    final content = ListView(
      padding: const EdgeInsets.fromLTRB(16, 12, 16, 32),
      children: [
        DextopGroup(
          children: [
            DextopToggle(
              icon: M3EIcons.vibration_rounded,
              value: _hapticsEnabled,
              onChanged: _setHapticsEnabled,
              title: l.keyboardHaptics,
              subtitle: l.keyboardHapticsDescription,
            ),
          ],
        ),
        if (_hapticsEnabled) ...[
          const SizedBox(height: 12),
          DextopSliderTile(
            icon: M3EIcons.tune_rounded,
            title: l.hapticsStrength,
            valueLabel: '$_hapticsStrength%',
            value: _hapticsStrength.toDouble(),
            min: 1,
            max: 100,
            divisions: 99,
            onChanged: (value) =>
                setState(() => _hapticsStrength = value.round()),
            onChangeEnd: _setHapticsStrength,
          ),
        ],
      ],
    );
    if (widget.embedded) return content;
    return Scaffold(
      backgroundColor: colors.surface,
      appBar: M3EAppBar.top(
        automaticallyImplyLeading: true,
        titleText: l.keyboardSettingsTitle,
      ),
      body: content,
    );
  }
}
