import 'dart:io';

import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:free_dextop/main.dart';
import 'package:shared_preferences/shared_preferences.dart';

const _runUiAudit = bool.fromEnvironment('UI_AUDIT', defaultValue: false);

Future<void> _loadRealFonts() async {
  final flexFile = File('assets/fonts/GoogleSansFlex.ttf');
  if (flexFile.existsSync()) {
    final bytes = await flexFile.readAsBytes();
    final loader = FontLoader('GoogleSansFlex')
      ..addFont(Future.value(ByteData.view(bytes.buffer)));
    await loader.load();
  }
  final flutterRoot = Platform.environment['FLUTTER_ROOT'];
  if (flutterRoot != null) {
    final candidates = [
      '$flutterRoot/bin/cache/artifacts/material_fonts/MaterialIcons-Regular.otf',
      '$flutterRoot/bin/cache/artifacts/material_fonts/Roboto-Regular.ttf',
    ];
    final iconsFile = File(candidates[0]);
    if (iconsFile.existsSync()) {
      final bytes = await iconsFile.readAsBytes();
      final loader = FontLoader('MaterialIcons')
        ..addFont(Future.value(ByteData.view(bytes.buffer)));
      await loader.load();
    }
    final robotoFile = File(candidates[1]);
    if (robotoFile.existsSync()) {
      final bytes = await robotoFile.readAsBytes();
      final loader = FontLoader('Roboto')
        ..addFont(Future.value(ByteData.view(bytes.buffer)));
      await loader.load();
    }
  }
}

void main() {
  if (!_runUiAudit) {
    test('ui audit skipped unless --dart-define=UI_AUDIT=true', () {});
    return;
  }

  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('app.freedextop/display');

  setUpAll(() async {
    await _loadRealFonts();
  });

  void installMockChannel({
    bool active = false,
    bool shizukuGranted = true,
    bool overlayGranted = true,
  }) {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      switch (call.method) {
        case 'status':
          return {
            'active': active,
            'privileged': shizukuGranted,
            'shizukuInstalled': true,
            'shizukuRunning': true,
            'shizukuGranted': shizukuGranted,
            'overlayGranted': overlayGranted,
            'accessibilityEnabled': true,
            'windowManager': 'book',
          };
        case 'launchContext':
          return {
            'desktopWindow': false,
            'externalDisplay': false,
            'windowed': false,
          };
        case 'vdexDisplayStatus':
          return {
            'running': true,
            'connected': false,
            'connectionState': 'listening',
            'transport': '',
            'error': '',
            'bitrateMbps': 14,
            'port': 47920,
            'addresses': ['192.168.1.57'],
            'mirrorMode': false,
            'clientAddress': '',
            'password': 'VDX-4829',
            'secured': true,
          };
        case 'consumeTileAction':
          return false;
        case 'consumeShortcutAction':
          return null;
      }
      return null;
    });
  }

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  Future<void> pumpFrames(WidgetTester tester, [int count = 20]) async {
    for (var i = 0; i < count; i++) {
      await tester.pump(const Duration(milliseconds: 50));
    }
  }

  Future<void> configureViewport(
    WidgetTester tester,
    Size logicalSize,
    Brightness brightness,
  ) async {
    tester.view.devicePixelRatio = 1.0;
    tester.view.physicalSize = logicalSize;
    tester.platformDispatcher.platformBrightnessTestValue = brightness;
    addTearDown(() {
      tester.view.resetPhysicalSize();
      tester.view.resetDevicePixelRatio();
      tester.platformDispatcher.clearPlatformBrightnessTestValue();
    });
  }

  testWidgets('01 home tablet dark', (tester) async {
    await configureViewport(tester, const Size(1280, 800), Brightness.dark);
    SharedPreferences.setMockInitialValues({'setup_completed': true, 'theme_mode': 'dark'});
    installMockChannel();
    await tester.pumpWidget(const DextopApp());
    await pumpFrames(tester);
    await expectLater(find.byType(DextopApp), matchesGoldenFile('ui_audit_out/flutter_01_home_tablet_dark.png'));
  });

  testWidgets('02 home tablet light', (tester) async {
    await configureViewport(tester, const Size(1280, 800), Brightness.light);
    SharedPreferences.setMockInitialValues({'setup_completed': true, 'theme_mode': 'light'});
    installMockChannel();
    await tester.pumpWidget(const DextopApp());
    await pumpFrames(tester);
    await expectLater(find.byType(DextopApp), matchesGoldenFile('ui_audit_out/flutter_02_home_tablet_light.png'));
  });

  testWidgets('03 home phone dark', (tester) async {
    await configureViewport(tester, const Size(412, 915), Brightness.dark);
    SharedPreferences.setMockInitialValues({'setup_completed': true, 'theme_mode': 'dark'});
    installMockChannel();
    await tester.pumpWidget(const DextopApp());
    await pumpFrames(tester);
    await expectLater(find.byType(DextopApp), matchesGoldenFile('ui_audit_out/flutter_03_home_phone_dark.png'));
  });

  testWidgets('04 setup tablet dark', (tester) async {
    await configureViewport(tester, const Size(1280, 800), Brightness.dark);
    SharedPreferences.setMockInitialValues({'setup_completed': false, 'theme_mode': 'dark'});
    installMockChannel(shizukuGranted: false, overlayGranted: false);
    await tester.pumpWidget(const DextopApp());
    await pumpFrames(tester);
    await expectLater(find.byType(DextopApp), matchesGoldenFile('ui_audit_out/flutter_04_setup_tablet_dark.png'));
  });

  testWidgets('05 features tablet dark', (tester) async {
    await configureViewport(tester, const Size(1280, 800), Brightness.dark);
    SharedPreferences.setMockInitialValues({'setup_completed': true, 'theme_mode': 'dark'});
    installMockChannel();
    await tester.pumpWidget(const DextopApp());
    await pumpFrames(tester);
    final featuresTab = find.text('Features');
    if (featuresTab.evaluate().isNotEmpty) {
      await tester.tap(featuresTab.last);
      await pumpFrames(tester);
    }
    await expectLater(find.byType(DextopApp), matchesGoldenFile('ui_audit_out/flutter_05_features_tablet_dark.png'));
  });

  testWidgets('06 settings tablet dark', (tester) async {
    await configureViewport(tester, const Size(1280, 800), Brightness.dark);
    SharedPreferences.setMockInitialValues({'setup_completed': true, 'theme_mode': 'dark'});
    installMockChannel();
    await tester.pumpWidget(const DextopApp());
    await pumpFrames(tester);
    final settingsTab = find.text('Settings');
    if (settingsTab.evaluate().isNotEmpty) {
      await tester.tap(settingsTab.last);
      await pumpFrames(tester);
    }
    await expectLater(find.byType(DextopApp), matchesGoldenFile('ui_audit_out/flutter_06_settings_tablet_dark.png'));
  });

  testWidgets('07 settings tablet light', (tester) async {
    await configureViewport(tester, const Size(1280, 800), Brightness.light);
    SharedPreferences.setMockInitialValues({'setup_completed': true, 'theme_mode': 'light'});
    installMockChannel();
    await tester.pumpWidget(const DextopApp());
    await pumpFrames(tester);
    final settingsTab = find.text('Settings');
    if (settingsTab.evaluate().isNotEmpty) {
      await tester.tap(settingsTab.last);
      await pumpFrames(tester);
    }
    await expectLater(find.byType(DextopApp), matchesGoldenFile('ui_audit_out/flutter_07_settings_tablet_light.png'));
  });
}
