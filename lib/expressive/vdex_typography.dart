import 'package:material_ui/material_ui.dart';

/// Crisp vector Vdex app logo mark matching `ic_vdex_logo.xml` / `ic_launcher_foreground.xml`.
class VdexLogoMark extends StatelessWidget {
  const VdexLogoMark({
    super.key,
    this.size = 32,
    this.badged = false,
    this.color,
    this.badgeColor,
    this.borderRadius,
  });

  final double size;
  final bool badged;
  final Color? color;
  final Color? badgeColor;
  final double? borderRadius;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final fg = color ?? (badged ? scheme.onPrimaryContainer : scheme.primary);
    final glyph = CustomPaint(
      size: Size.square(badged ? size * 0.62 : size),
      painter: _VdexLogoPainter(fg),
    );
    if (!badged) return glyph;
    return Container(
      width: size,
      height: size,
      decoration: BoxDecoration(
        color: badgeColor ?? scheme.primaryContainer,
        borderRadius: BorderRadius.circular(borderRadius ?? size * 0.28),
      ),
      alignment: Alignment.center,
      child: glyph,
    );
  }
}

class _VdexLogoPainter extends CustomPainter {
  const _VdexLogoPainter(this.color);

  final Color color;

  static final Path _unitPath = _buildUnitPath();

  static Path _buildUnitPath() {
    // Exact coordinates from android/app/src/main/res/drawable/ic_vdex_logo.xml
    // transformed into 0..24 viewport space via scale=0.029326, translate=-3.014663.
    const s = 0.029326 / 24.0;
    const t = -3.014663 / 24.0;
    double tx(double x) => x * s + t;
    double ty(double y) => y * s + t;

    final p = Path()..fillType = PathFillType.evenOdd;
    // Top bar segment inside the V
    p.moveTo(tx(403.5), ty(273.0));
    p.lineTo(tx(418.0), ty(301.0));
    p.lineTo(tx(422.5), ty(307.0));
    p.lineTo(tx(601.0), ty(307.0));
    p.lineTo(tx(602.5), ty(306.0));
    p.lineTo(tx(620.5), ty(273.5));
    p.close();

    // Monitor frame + stand + V glyph
    const pts = <List<double>>[
      [230.0, 176.0], [228.5, 180.0], [228.5, 185.0], [231.0, 191.0],
      [502.5, 682.5], [501.5, 683.5], [205.5, 683.5], [204.5, 682.5],
      [204.5, 307.5], [205.5, 306.5], [256.0, 306.5], [237.0, 273.0],
      [201.5, 273.0], [196.0, 274.0], [187.5, 277.5], [179.0, 284.5],
      [173.0, 294.0], [170.5, 305.5], [170.5, 725.5], [171.0, 730.0],
      [174.0, 738.5], [180.5, 747.5], [191.0, 754.5], [200.0, 757.0],
      [444.5, 757.0], [445.5, 760.0], [438.0, 804.0], [435.5, 810.0],
      [430.0, 816.0], [423.0, 819.0], [394.5, 819.0], [386.5, 821.0],
      [381.5, 823.5], [374.0, 830.5], [369.0, 841.0], [369.0, 848.5],
      [373.5, 852.5], [646.5, 853.0], [650.0, 852.5], [653.5, 850.0],
      [654.5, 848.0], [654.5, 841.5], [650.0, 831.5], [642.5, 824.0],
      [637.0, 821.0], [629.5, 819.0], [600.5, 819.0], [593.5, 816.0],
      [588.5, 811.0], [585.5, 804.5], [577.5, 758.5], [579.0, 757.0],
      [823.0, 757.0], [834.5, 753.5], [840.5, 749.5], [845.5, 744.5],
      [851.5, 733.5], [853.0, 725.5], [853.0, 306.0], [851.0, 295.5],
      [845.5, 286.0], [835.0, 277.0], [824.5, 273.5], [786.0, 273.0],
      [767.5, 306.0], [818.0, 306.5], [819.0, 307.5], [819.0, 682.5],
      [818.0, 683.5], [521.0, 683.0], [528.5, 668.0], [791.5, 192.5],
      [794.5, 186.0], [795.0, 180.5], [793.0, 175.5], [790.5, 173.0],
      [787.0, 171.0], [725.0, 170.5], [717.0, 173.0], [712.0, 177.5],
      [512.0, 540.5], [510.5, 540.0], [311.5, 177.5], [306.5, 173.0],
      [298.0, 170.5], [236.5, 171.0],
    ];
    p.moveTo(tx(pts[0][0]), ty(pts[0][1]));
    for (var i = 1; i < pts.length; i++) {
      p.lineTo(tx(pts[i][0]), ty(pts[i][1]));
    }
    p.close();
    return p;
  }

  @override
  void paint(Canvas canvas, Size size) {
    canvas.save();
    canvas.scale(size.width, size.height);
    canvas.drawPath(
      _unitPath,
      Paint()
        ..color = color
        ..style = PaintingStyle.fill
        ..isAntiAlias = true,
    );
    canvas.restore();
  }

  @override
  bool shouldRepaint(_VdexLogoPainter oldDelegate) => oldDelegate.color != color;
}

/// Vdex logo mark + Google Sans Flex wordmark that morphs on hover and press.
class VdexWordmark extends StatefulWidget {
  const VdexWordmark({
    super.key,
    this.size = 28,
    this.interactive = true,
    this.subtitle,
  });

  final double size;
  final bool interactive;
  final String? subtitle;

  @override
  State<VdexWordmark> createState() => _VdexWordmarkState();
}

class _VdexWordmarkState extends State<VdexWordmark> {
  bool _hovered = false;
  bool _pressed = false;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final grad = _pressed ? 100.0 : (_hovered ? 65.0 : 0.0);
    final rondBoost = _pressed ? 25.0 : (_hovered ? 15.0 : 0.0);
    final wdthBoost = _pressed ? 8.0 : (_hovered ? 4.0 : 0.0);

    Widget glyph(
      String ch, {
      required double scale,
      required double wght,
      required double wdth,
      required double rond,
      required Color color,
    }) {
      final fontSize = widget.size * scale;
      return AnimatedDefaultTextStyle(
        duration: const Duration(milliseconds: 220),
        curve: Curves.easeOutCubic,
        style: TextStyle(
          fontFamily: 'GoogleSansFlex',
          fontSize: fontSize,
          height: 1.0,
          fontWeight: FontWeight.w400,
          letterSpacing: -0.6,
          color: color,
          fontVariations: [
            FontVariation('wght', wght.clamp(1.0, 1000.0)),
            FontVariation('wdth', (wdth + wdthBoost).clamp(25.0, 151.0)),
            FontVariation('GRAD', grad.clamp(0.0, 100.0)),
            FontVariation('ROND', (rond + rondBoost).clamp(0.0, 100.0)),
            FontVariation('opsz', fontSize.clamp(6.0, 144.0)),
          ],
        ),
        child: Text(ch, maxLines: 1, softWrap: false),
      );
    }

    final row = Row(
      mainAxisSize: MainAxisSize.min,
      crossAxisAlignment: CrossAxisAlignment.center,
      children: [
        VdexLogoMark(
          size: widget.size * 1.08,
          badged: true,
          borderRadius: widget.size * 0.30,
        ),
        const SizedBox(width: 10),
        Row(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.baseline,
          textBaseline: TextBaseline.alphabetic,
          children: [
            glyph('V', scale: 1.18, wght: 820, wdth: 112, rond: 85, color: scheme.primary),
            glyph('d', scale: 0.94, wght: 640, wdth: 96, rond: 65, color: scheme.onSurface),
            glyph('e', scale: 0.94, wght: 520, wdth: 94, rond: 55, color: scheme.onSurface),
            glyph('x', scale: 1.02, wght: 720, wdth: 108, rond: 80, color: scheme.tertiary),
          ],
        ),
        if (widget.subtitle != null) ...[
          const SizedBox(width: 10),
          ExpressiveFlexText(
            widget.subtitle!,
            fontSize: (widget.size * 0.44).clamp(11.0, 16.0),
            baseWeight: 520,
            color: scheme.onSurfaceVariant,
          ),
        ],
      ],
    );

    if (!widget.interactive) return row;

    return MouseRegion(
      onEnter: (_) => setState(() => _hovered = true),
      onExit: (_) => setState(() {
        _hovered = false;
        _pressed = false;
      }),
      child: GestureDetector(
        behavior: HitTestBehavior.translucent,
        onTapDown: (_) => setState(() => _pressed = true),
        onTapUp: (_) => setState(() => _pressed = false),
        onTapCancel: () => setState(() => _pressed = false),
        child: row,
      ),
    );
  }
}

/// Google Sans Flex text that morphs GRAD, ROND, and width on hover and press
/// without layout jitter, emphasizing Material 3 Expressive typography.
class ExpressiveFlexText extends StatefulWidget {
  const ExpressiveFlexText(
    this.text, {
    super.key,
    this.fontSize = 16,
    this.baseWeight = 520,
    this.activeWeight = 680,
    this.baseWidth = 100,
    this.baseRound = 35,
    this.isActive = false,
    this.color,
    this.maxLines = 1,
    this.overflow = TextOverflow.ellipsis,
  });

  final String text;
  final double fontSize;
  final double baseWeight;
  final double activeWeight;
  final double baseWidth;
  final double baseRound;
  final bool isActive;
  final Color? color;
  final int? maxLines;
  final TextOverflow overflow;

  @override
  State<ExpressiveFlexText> createState() => _ExpressiveFlexTextState();
}

class _ExpressiveFlexTextState extends State<ExpressiveFlexText> {
  bool _hovered = false;
  bool _pressed = false;

  @override
  Widget build(BuildContext context) {
    final wght = widget.isActive ? widget.activeWeight : widget.baseWeight;
    final grad = _pressed ? 100.0 : (_hovered ? 60.0 : 0.0);
    final rond = _pressed
        ? 100.0
        : (_hovered || widget.isActive ? (widget.baseRound + 45).clamp(0.0, 100.0) : widget.baseRound);
    final wdth = _pressed
        ? (widget.baseWidth + 5).clamp(25.0, 151.0)
        : (_hovered ? (widget.baseWidth + 2).clamp(25.0, 151.0) : widget.baseWidth);

    return MouseRegion(
      onEnter: (_) => setState(() => _hovered = true),
      onExit: (_) => setState(() {
        _hovered = false;
        _pressed = false;
      }),
      child: GestureDetector(
        behavior: HitTestBehavior.translucent,
        onTapDown: (_) => setState(() => _pressed = true),
        onTapUp: (_) => setState(() => _pressed = false),
        onTapCancel: () => setState(() => _pressed = false),
        child: AnimatedDefaultTextStyle(
          duration: const Duration(milliseconds: 190),
          curve: Curves.easeOutCubic,
          style: TextStyle(
            fontFamily: 'GoogleSansFlex',
            fontSize: widget.fontSize,
            fontWeight: FontWeight.w400,
            color: widget.color ?? Theme.of(context).colorScheme.onSurface,
            fontVariations: [
              FontVariation('wght', wght.clamp(1.0, 1000.0)),
              FontVariation('wdth', wdth),
              FontVariation('GRAD', grad),
              FontVariation('ROND', rond),
              FontVariation('opsz', widget.fontSize.clamp(6.0, 144.0)),
            ],
          ),
          child: Text(
            widget.text,
            maxLines: widget.maxLines,
            overflow: widget.overflow,
          ),
        ),
      ),
    );
  }
}
