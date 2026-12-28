import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:qr_flutter/qr_flutter.dart';

import '../../../core/security/crypto_store.dart';
import '../../../models/source_config.dart';
import '../../theme/rw_theme_tokens.dart';

/// 离线加密配置导入 / 导出弹窗（zlib + PBKDF2 + AES-256-GCM + 二维码/短串）。
/// 仅包含单一 OpenList 服务连接配置，不携带任何播放记录、缩略图或收藏。
class ConfigTransferDialog extends StatefulWidget {
  final OpenListSource? currentConnection;
  final String currentCatalogUrl;
  final String currentCatalogToken;
  final Future<void> Function(OpenListSource imported) onImport;
  final Future<void> Function(ConnectionExportBundle bundle)? onImportFull;

  const ConfigTransferDialog({
    super.key,
    required this.currentConnection,
    this.currentCatalogUrl = '',
    this.currentCatalogToken = '',
    required this.onImport,
    this.onImportFull,
  });

  @override
  State<ConfigTransferDialog> createState() => _ConfigTransferDialogState();
}

class _ConfigTransferDialogState extends State<ConfigTransferDialog>
    with SingleTickerProviderStateMixin {
  late final TabController _tabCtrl;
  final _crypto = CryptoStore();
  final _exportPassCtrl = TextEditingController();
  final _importUriCtrl = TextEditingController();
  final _importPassCtrl = TextEditingController();

  String? _exportedUri;
  String? _error;
  String? _status;
  bool _busy = false;

  @override
  void initState() {
    super.initState();
    _tabCtrl = TabController(
      length: 2,
      vsync: this,
      initialIndex: widget.currentConnection == null ? 1 : 0,
    );
  }

  @override
  void dispose() {
    _tabCtrl.dispose();
    _exportPassCtrl.dispose();
    _importUriCtrl.dispose();
    _importPassCtrl.dispose();
    super.dispose();
  }

  Future<void> _doExport() async {
    final conn = widget.currentConnection;
    if (conn == null || conn.baseUrl.trim().isEmpty) {
      setState(() => _error = '当前尚未保存有效的 OpenList 连接配置，无法导出');
      return;
    }
    final pass = _exportPassCtrl.text.trim();
    if (pass.length < 4) {
      setState(() => _error = '请输入至少 4 位加密口令');
      return;
    }
    setState(() {
      _busy = true;
      _error = null;
      _status = null;
    });
    try {
      final uri = await _crypto.exportConnectionBundle(
        connection: conn,
        passphrase: pass,
        catalogUrl: widget.currentCatalogUrl,
        catalogToken: widget.currentCatalogToken,
      );
      if (!mounted) return;
      setState(() {
        _exportedUri = uri;
        _status = widget.currentCatalogUrl.trim().isNotEmpty
            ? '已生成离线加密配置码（含 OpenList 连接与海报墙索引地址）'
            : '已生成离线加密配置码（仅包含当前 OpenList 连接信息）';
      });
    } catch (e) {
      if (!mounted) return;
      setState(() => _error = '导出失败: $e');
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _doImport() async {
    final uri = _importUriCtrl.text.trim();
    final pass = _importPassCtrl.text.trim();
    if (uri.isEmpty || pass.isEmpty) {
      setState(() => _error = '请填写导入短串与解密口令');
      return;
    }
    setState(() {
      _busy = true;
      _error = null;
      _status = null;
    });
    try {
      final full = await _crypto.importConnectionBundleFull(
        bundleUri: uri,
        passphrase: pass,
      );
      if (widget.onImportFull != null) {
        await widget.onImportFull!(full);
      } else {
        await widget.onImport(full.connection);
      }
      if (mounted) {
        Navigator.of(context).pop();
      }
    } catch (e) {
      if (!mounted) return;
      setState(() => _error = '解密导入失败（请核对口令与短串）: $e');
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final t = context.rwTokens;
    return AlertDialog(
      title: const Text('离线加密配置导入 / 导出'),
      content: SizedBox(
        width: 520,
        height: 450,
        child: Column(
          children: [
            Container(
              padding: const EdgeInsets.all(4),
              decoration: BoxDecoration(
                color: t.surfaceContainerHigh
                    .withValues(alpha: t.isDark ? 0.65 : 0.8),
                borderRadius: BorderRadius.circular(RwRadii.pill),
              ),
              child: TabBar(
                controller: _tabCtrl,
                dividerColor: Colors.transparent,
                indicatorSize: TabBarIndicatorSize.tab,
                indicator: BoxDecoration(
                  color: t.inverseSurface,
                  borderRadius: BorderRadius.circular(RwRadii.pill),
                ),
                labelColor: t.inverseOnSurface,
                unselectedLabelColor: t.onSurfaceVariant,
                tabs: const [
                  Tab(text: '加密导出', height: 34),
                  Tab(text: '解密导入', height: 34),
                ],
              ),
            ),
            const SizedBox(height: 14),
            if (_error != null)
              Padding(
                padding: const EdgeInsets.only(bottom: 8),
                child: Text(_error!, style: RwTypography.bodySm(t.error)),
              ),
            if (_status != null)
              Padding(
                padding: const EdgeInsets.only(bottom: 8),
                child:
                    Text(_status!, style: RwTypography.bodySm(t.statusOnline)),
              ),
            Expanded(
              child: TabBarView(
                controller: _tabCtrl,
                children: [
                  SingleChildScrollView(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.stretch,
                      children: [
                        Text(
                          '仅加密导出当前 OpenList 连接信息，不包含任何本地播放历史、缩略图、收藏与字幕偏好。',
                          style: RwTypography.bodySm(t.onSurfaceVariant),
                        ),
                        const SizedBox(height: 10),
                        TextField(
                          controller: _exportPassCtrl,
                          obscureText: true,
                          decoration: const InputDecoration(
                            labelText: '导出加密口令',
                            hintText: '至少 4 位字符，导入时需凭此口令解密',
                          ),
                        ),
                        const SizedBox(height: 12),
                        FilledButton.icon(
                          onPressed: _busy ? null : _doExport,
                          icon: const Icon(Icons.lock_outline_rounded, size: 17),
                          label: const Text('生成加密短串与二维码'),
                        ),
                        if (_exportedUri != null) ...[
                          const SizedBox(height: 14),
                          Center(
                            child: Container(
                              decoration: BoxDecoration(
                                color: Colors.white,
                                borderRadius:
                                    BorderRadius.circular(RwRadii.md),
                              ),
                              padding: const EdgeInsets.all(10),
                              child: QrImageView(
                                data: _exportedUri!,
                                size: 164,
                              ),
                            ),
                          ),
                          const SizedBox(height: 10),
                          SelectableText(
                            _exportedUri!,
                            maxLines: 3,
                            style: RwTypography.monoSm(
                              t.onSurfaceVariant,
                              fontSize: 11,
                            ),
                          ),
                          const SizedBox(height: 10),
                          OutlinedButton.icon(
                            onPressed: () {
                              Clipboard.setData(
                                ClipboardData(text: _exportedUri!),
                              );
                              setState(() => _status = '已复制到剪贴板');
                            },
                            icon: const Icon(Icons.copy_rounded, size: 16),
                            label: const Text('复制导入短串'),
                          ),
                        ],
                      ],
                    ),
                  ),
                  SingleChildScrollView(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.stretch,
                      children: [
                        Text(
                          '导入后将替换当前 OpenList 连接配置（兼容旧版配置码），本地历史与收藏不受影响。',
                          style: RwTypography.bodySm(t.onSurfaceVariant),
                        ),
                        const SizedBox(height: 10),
                        TextField(
                          controller: _importUriCtrl,
                          maxLines: 4,
                          decoration: InputDecoration(
                            labelText: 'rwplayer://import?... 离线配置码',
                            suffixIcon: IconButton(
                              tooltip: '从剪贴板粘贴',
                              icon: const Icon(Icons.paste_rounded),
                              onPressed: () async {
                                final data =
                                    await Clipboard.getData(Clipboard.kTextPlain);
                                if (data?.text != null) {
                                  _importUriCtrl.text = data!.text!;
                                }
                              },
                            ),
                          ),
                        ),
                        const SizedBox(height: 12),
                        TextField(
                          controller: _importPassCtrl,
                          obscureText: true,
                          decoration: const InputDecoration(
                            labelText: '解密口令',
                          ),
                        ),
                        const SizedBox(height: 14),
                        FilledButton.icon(
                          onPressed: _busy ? null : _doImport,
                          icon: const Icon(Icons.download_done_rounded, size: 18),
                          label: const Text('解密并应用连接配置'),
                        ),
                      ],
                    ),
                  ),
                ],
              ),
            ),
          ],
        ),
      ),
      actions: [
        TextButton(
          onPressed: () => Navigator.of(context).pop(),
          child: const Text('关闭'),
        ),
      ],
    );
  }
}
