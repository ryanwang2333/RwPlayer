import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

/// Android TV 遥控器 D-Pad 焦点友好卡片组件。
/// 支持方向键获焦高亮边框、微幅缩放及 OK/Enter 确认触发。
class TvFocusCard extends StatefulWidget {
  final Widget child;
  final VoidCallback onSelect;
  final bool autofocus;

  const TvFocusCard({
    super.key,
    required this.child,
    required this.onSelect,
    this.autofocus = false,
  });

  @override
  State<TvFocusCard> createState() => _TvFocusCardState();
}

class _TvFocusCardState extends State<TvFocusCard> {
  bool _focused = false;

  @override
  Widget build(BuildContext context) {
    return Focus(
      autofocus: widget.autofocus,
      onFocusChange: (focused) => setState(() => _focused = focused),
      onKeyEvent: (node, event) {
        if (event is KeyDownEvent &&
            (event.logicalKey == LogicalKeyboardKey.select ||
                event.logicalKey == LogicalKeyboardKey.enter ||
                event.logicalKey == LogicalKeyboardKey.gameButtonA)) {
          widget.onSelect();
          return KeyEventResult.handled;
        }
        return KeyEventResult.ignored;
      },
      child: GestureDetector(
        onTap: widget.onSelect,
        child: AnimatedScale(
          scale: _focused ? 1.05 : 1.0,
          duration: const Duration(milliseconds: 120),
          child: AnimatedContainer(
            duration: const Duration(milliseconds: 120),
            decoration: BoxDecoration(
              borderRadius: BorderRadius.circular(12),
              border: Border.all(
                color: _focused ? Colors.lightBlueAccent : Colors.white12,
                width: _focused ? 3 : 1,
              ),
              boxShadow: _focused
                  ? [
                      BoxShadow(
                        color: Colors.lightBlueAccent.withValues(alpha: 0.35),
                        blurRadius: 16,
                      ),
                    ]
                  : const [],
            ),
            child: ClipRRect(
              borderRadius: BorderRadius.circular(10),
              child: widget.child,
            ),
          ),
        ),
      ),
    );
  }
}
