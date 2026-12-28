import 'package:flutter/material.dart';

import '../../../core/catalog/catalog_service.dart';
import '../../../core/security/crypto_store.dart';
import '../../../core/network/openlist_api.dart';
import '../../../models/source_config.dart';
import '../../theme/rw_glass.dart';
import '../../theme/rw_theme_tokens.dart';
import 'config_transfer_dialog.dart';
import '../../../core/utils/media_utils.dart';

/// 设置 → OpenList 连接 的极简登录卡片与默认折叠「高级设置」面板。
///
/// 默认视图仅保留 3 个核心输入框（服务器地址 / 用户名 / 密码）与 1 个主按钮「登录并保存」：
/// 一键串联 OpenList 登录获取 JWT → 保存连接配置 → 触发海报墙自动发现与同步。
/// 所有低频连接/索引参数（协议模式、代理策略、根目录、2FA、手动 JWT、自定义海报墙索引）
/// 统一收拢在下方默认折叠的「高级设置」面板中，保持日/夜双主题一致且零 1px 硬实线。
class OpenListConnectionCard extends StatefulWidget {
  final OpenListSource? connection;
  final String catalogUrl;
  final String catalogToken;
  final int catalogItemCount;
  final DateTime? catalogSyncedAt;
  final CatalogSourceKind catalogSourceKind;
  final bool catalogSyncing;
  final OpenListApiClient api;
  final Future<void> Function(OpenListSource? next) onConnectionChanged;
  final Future<CatalogSyncResult> Function(OpenListSource next)?
      onSaveConnectionAndSync;
  final Future<void> Function({
    required String catalogUrl,
    required String catalogToken,
  })? onCatalogConfigChanged;
  final Future<CatalogSyncResult> Function({
    required String catalogUrl,
    required String catalogToken,
  })? onTestAndSyncCatalog;
  final Future<void> Function(ConnectionExportBundle bundle)? onImportFull;

  const OpenListConnectionCard({
    super.key,
    required this.connection,
    this.catalogUrl = '',
    this.catalogToken = '',
    this.catalogItemCount = 0,
    this.catalogSyncedAt,
    this.catalogSourceKind = CatalogSourceKind.none,
    this.catalogSyncing = false,
    required this.api,
    required this.onConnectionChanged,
    this.onSaveConnectionAndSync,
    this.onCatalogConfigChanged,
    this.onTestAndSyncCatalog,
    this.onImportFull,
  });

  @override
  State<OpenListConnectionCard> createState() => _OpenListConnectionCardState();
}

class _OpenListConnectionCardState extends State<OpenListConnectionCard> {
  late SourceMode _mode;
  late bool? _bypassSystemProxy;
  late final TextEditingController _urlCtrl;
  late final TextEditingController _rootCtrl;
  late final TextEditingController _userCtrl;
  late final TextEditingController _passCtrl;
  late final TextEditingController _otpCtrl;
  late final TextEditingController _tokenCtrl;
  late final TextEditingController _catalogUrlCtrl;
  late final TextEditingController _catalogTokenCtrl;

  bool _advancedExpanded = false;
  bool _obscurePass = true;
  bool _obscureJwt = true;
  bool _obscureCatalogToken = true;

  bool _submitting = false;
  String? _statusMessage;
  bool _statusOk = false;

  bool _savingAdvanced = false;
  bool _syncingCatalogManual = false;
  String? _advancedStatusMessage;
  bool _advancedStatusOk = false;

  @override
  void initState() {
    super.initState();
    final c = widget.connection;
    _mode = c?.mode ?? SourceMode.openlistApi;
    _bypassSystemProxy = c?.bypassSystemProxy;
    _urlCtrl = TextEditingController(text: c?.baseUrl ?? 'https://');
    _rootCtrl = TextEditingController(text: c?.rootPath ?? '/');
    _userCtrl = TextEditingController(text: c?.username ?? '');
    _passCtrl = TextEditingController(text: c?.password ?? '');
    _otpCtrl = TextEditingController();
    _tokenCtrl = TextEditingController(text: c?.token ?? '');
    _catalogUrlCtrl = TextEditingController(text: widget.catalogUrl);
    _catalogTokenCtrl = TextEditingController(text: widget.catalogToken);
  }

  @override
  void didUpdateWidget(covariant OpenListConnectionCard oldWidget) {
    super.didUpdateWidget(oldWidget);
    final oldC = oldWidget.connection;
    final newC = widget.connection;
    final changedExternally = oldC?.baseUrl != newC?.baseUrl ||
        oldC?.mode != newC?.mode ||
        oldC?.rootPath != newC?.rootPath ||
        oldC?.username != newC?.username ||
        oldC?.password != newC?.password ||
        oldC?.token != newC?.token ||
        oldC?.bypassSystemProxy != newC?.bypassSystemProxy;
    if (changedExternally) {
      _applyConnectionToFields(newC);
    }
    if (oldWidget.catalogUrl != widget.catalogUrl &&
        _catalogUrlCtrl.text != widget.catalogUrl) {
      _catalogUrlCtrl.text = widget.catalogUrl;
    }
    if (oldWidget.catalogToken != widget.catalogToken &&
        _catalogTokenCtrl.text != widget.catalogToken) {
      _catalogTokenCtrl.text = widget.catalogToken;
    }
  }

  void _applyConnectionToFields(OpenListSource? c) {
    _mode = c?.mode ?? SourceMode.openlistApi;
    _bypassSystemProxy = c?.bypassSystemProxy;
    _urlCtrl.text = c?.baseUrl ?? 'https://';
    _rootCtrl.text = c?.rootPath ?? '/';
    _userCtrl.text = c?.username ?? '';
    _passCtrl.text = c?.password ?? '';
    _otpCtrl.clear();
    _tokenCtrl.text = c?.token ?? '';
  }

  @override
  void dispose() {
    _urlCtrl.dispose();
    _rootCtrl.dispose();
    _userCtrl.dispose();
    _passCtrl.dispose();
    _otpCtrl.dispose();
    _tokenCtrl.dispose();
    _catalogUrlCtrl.dispose();
    _catalogTokenCtrl.dispose();
    super.dispose();
  }

  OpenListSource? _buildConnection() {
    final baseUrl = _urlCtrl.text.trim().replaceAll(RegExp(r'/$'), '');
    if (baseUrl.isEmpty || baseUrl == 'https://' || baseUrl == 'http://') {
      return null;
    }
    final uri = Uri.tryParse(baseUrl);
    if (uri == null ||
        !uri.hasScheme ||
        (uri.scheme.toLowerCase() != 'http' &&
            uri.scheme.toLowerCase() != 'https')) {
      return null;
    }
    final rootRaw = _rootCtrl.text.trim();
    final rootNorm = LocalAppState.normalizePath(rootRaw.isEmpty ? '/' : rootRaw);
    return OpenListSource(
      id: widget.connection?.id ?? OpenListSource.defaultId,
      name: 'OpenList',
      mode: _mode,
      baseUrl: baseUrl,
      token: _tokenCtrl.text.trim().isEmpty ? null : _tokenCtrl.text.trim(),
      username: _userCtrl.text.trim().isEmpty ? null : _userCtrl.text.trim(),
      password: _passCtrl.text.isEmpty ? null : _passCtrl.text,
      rootPath: rootNorm,
      bypassSystemProxy: _bypassSystemProxy,
    );
  }

  String _formatSyncTime(DateTime? dt) {
    if (dt == null) return '尚未同步';
    return MediaUtils.formatRelativeTime(dt.toLocal().millisecondsSinceEpoch);
  }

  String _sourceLabel(CatalogSourceKind kind) {
    return switch (kind) {
      CatalogSourceKind.customUrl => '自定义索引',
      CatalogSourceKind.autoDiscovered => '自动发现',
      CatalogSourceKind.openlistRoot => '网盘根目录',
      CatalogSourceKind.cache => '本地缓存',
      CatalogSourceKind.none => '未索引',
    };
  }

  String _statusBadgeLabel(bool configured) {
    if (!configured) return '未配置';
    if (widget.catalogSyncing || _submitting) return '已连接 · 同步中';
    if (widget.catalogItemCount > 0) {
      return '已连接 · 海报墙 ${widget.catalogItemCount} 部';
    }
    return '已连接';
  }

  /// 一键串联：OpenList 登录获取 JWT → 保存连接配置 → 触发海报墙自动发现与同步。
  Future<void> _loginAndSave() async {
    final draft = _buildConnection();
    if (draft == null) {
      setState(() {
        _statusOk = false;
        _statusMessage = '请输入有效的服务器地址（需包含 http:// 或 https://）';
      });
      return;
    }

    setState(() {
      _submitting = true;
      _statusMessage = null;
      _statusOk = false;
    });

    try {
      var token = _tokenCtrl.text.trim();
      final user = _userCtrl.text.trim();
      final pass = _passCtrl.text;
      final otp = _otpCtrl.text.trim();

      if (_mode == SourceMode.openlistApi) {
        // 有账密时主动重新登录换取最新 JWT，确保密码更改后立即生效；仅填手动 JWT 时直接复用。
        if (user.isNotEmpty && pass.isNotEmpty) {
          token = await widget.api.login(
            baseUrl: draft.baseUrl,
            username: user,
            password: pass,
            otpCode: otp,
          );
          _tokenCtrl.text = token;
        } else if (token.isNotEmpty) {
          final check = await widget.api.listDir(
            source: draft.copyWith(token: token),
            path: draft.rootPath,
            otpCode: otp,
          );
          if (check.refreshedToken != null && check.refreshedToken!.isNotEmpty) {
            token = check.refreshedToken!;
            _tokenCtrl.text = token;
          }
        }
      } else {
        // WebDAV 模式做一次轻量目录探测
        await widget.api.listDir(
          source: draft.copyWith(token: token.isEmpty ? null : token),
          path: draft.rootPath,
        );
      }

      final nextConn = draft.copyWith(token: token.isEmpty ? null : token);
      CatalogSyncResult? syncRes;
      if (widget.onSaveConnectionAndSync != null) {
        syncRes = await widget.onSaveConnectionAndSync!(nextConn);
      } else {
        await widget.onConnectionChanged(nextConn);
      }

      if (!mounted) return;
      if (syncRes == null) {
        setState(() {
          _statusOk = true;
          _statusMessage = '已登录并保存连接配置';
        });
      } else if (syncRes.ok && !syncRes.silentNotFound) {
        final count = syncRes.catalog.items.length;
        final src = _sourceLabel(syncRes.sourceKind);
        final suffix = syncRes.notModified ? '（ETag 304 复用缓存）' : '';
        setState(() {
          _statusOk = true;
          _statusMessage = '已登录并保存 · 海报墙（$src）已同步 $count 部$suffix';
        });
      } else if (syncRes.silentNotFound) {
        setState(() {
          _statusOk = true;
          _statusMessage = '已登录并保存 · 未检测到海报墙索引（可正常浏览文件与音乐）';
        });
      } else {
        setState(() {
          _statusOk = true;
          _statusMessage =
              '已登录并保存 · 海报墙同步未命中：${syncRes!.errorMessage ?? "请稍后重试"}';
        });
      }
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _statusOk = false;
        _statusMessage = '登录或连接失败: $e';
      });
    } finally {
      if (mounted) setState(() => _submitting = false);
    }
  }

  Future<void> _saveAdvancedSettings() async {
    setState(() {
      _savingAdvanced = true;
      _advancedStatusMessage = null;
      _advancedStatusOk = false;
    });
    try {
      final draft = _buildConnection();
      if (draft != null) {
        await widget.onConnectionChanged(draft);
      }
      if (widget.onCatalogConfigChanged != null) {
        await widget.onCatalogConfigChanged!(
          catalogUrl: _catalogUrlCtrl.text.trim(),
          catalogToken: _catalogTokenCtrl.text.trim(),
        );
      }
      if (!mounted) return;
      setState(() {
        _advancedStatusOk = true;
        _advancedStatusMessage = '已保存高级设置';
      });
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _advancedStatusOk = false;
        _advancedStatusMessage = '保存高级设置失败: $e';
      });
    } finally {
      if (mounted) setState(() => _savingAdvanced = false);
    }
  }

  Future<void> _handleManualCatalogSync() async {
    final onSync = widget.onTestAndSyncCatalog;
    if (onSync == null) return;
    setState(() {
      _syncingCatalogManual = true;
      _advancedStatusMessage = null;
      _advancedStatusOk = false;
    });
    try {
      final result = await onSync(
        catalogUrl: _catalogUrlCtrl.text.trim(),
        catalogToken: _catalogTokenCtrl.text.trim(),
      );
      if (!mounted) return;
      if (!result.ok) {
        setState(() {
          _advancedStatusOk = false;
          _advancedStatusMessage = result.errorMessage ?? '同步失败';
        });
      } else if (result.silentNotFound) {
        setState(() {
          _advancedStatusOk = false;
          _advancedStatusMessage =
              '未检测到海报墙索引（留空时自动尝试发现文件、同主域名与根目录）';
        });
      } else {
        final src = _sourceLabel(result.sourceKind);
        final suffix = result.notModified ? '（ETag 304）' : '';
        setState(() {
          _advancedStatusOk = true;
          _advancedStatusMessage =
              '同步成功（$src）· 共 ${result.catalog.items.length} 部$suffix';
        });
      }
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _advancedStatusOk = false;
        _advancedStatusMessage = '同步失败: $e';
      });
    } finally {
      if (mounted) setState(() => _syncingCatalogManual = false);
    }
  }

  Future<void> _clearConnection() async {
    final t = context.rwTokens;
    final ok = await showDialog<bool>(
      context: context,
      builder: (_) => AlertDialog(
        title: const Text('清除连接配置'),
        content: Text(
          '确定清除当前 OpenList 服务器连接信息吗？该操作不会删除本机观看历史、缩略图或收藏记录。',
          style: RwTypography.bodySm(t.onSurfaceVariant),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.of(context).pop(false),
            child: const Text('取消'),
          ),
          FilledButton(
            style: FilledButton.styleFrom(
              backgroundColor: t.error,
              foregroundColor: t.isDark ? const Color(0xFF690005) : Colors.white,
            ),
            onPressed: () => Navigator.of(context).pop(true),
            child: const Text('清除'),
          ),
        ],
      ),
    );
    if (ok != true) return;
    await widget.onConnectionChanged(null);
    if (!mounted) return;
    setState(() {
      _statusOk = true;
      _statusMessage = '已清除连接配置';
    });
  }

  Future<void> _openTransferDialog() async {
    await showDialog<void>(
      context: context,
      builder: (_) => ConfigTransferDialog(
        currentConnection: _buildConnection() ?? widget.connection,
        currentCatalogUrl: _catalogUrlCtrl.text.trim(),
        currentCatalogToken: _catalogTokenCtrl.text.trim(),
        onImport: (imported) async {
          await widget.onConnectionChanged(imported);
          if (!mounted) return;
          setState(() {
            _statusOk = true;
            _statusMessage = '已导入并应用 OpenList 连接配置';
          });
        },
        onImportFull: widget.onImportFull == null
            ? null
            : (bundle) async {
                await widget.onImportFull!(bundle);
                if (!mounted) return;
                setState(() {
                  _statusOk = true;
                  _statusMessage = bundle.catalogUrl.isNotEmpty
                      ? '已导入 OpenList 连接与海报墙索引配置'
                      : '已导入并应用 OpenList 连接配置';
                });
              },
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    final t = context.rwTokens;
    final configured = widget.connection != null &&
        widget.connection!.baseUrl.trim().isNotEmpty;
    final syncing = _syncingCatalogManual || widget.catalogSyncing;

    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        // 极简登录主卡片：明面仅 3 个输入框 + 1 个主按钮
        Container(
          padding: const EdgeInsets.all(18),
          decoration: BoxDecoration(
            color: t.surfaceContainerLow.withValues(alpha: t.isDark ? 0.78 : 0.92),
            borderRadius: BorderRadius.circular(RwRadii.lg),
            border: Border.all(color: t.rimBorder),
          ),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              Row(
                children: [
                  Container(
                    width: 36,
                    height: 36,
                    decoration: BoxDecoration(
                      color: t.surfaceContainerHigh
                          .withValues(alpha: t.isDark ? 0.7 : 0.85),
                      borderRadius: BorderRadius.circular(RwRadii.base),
                    ),
                    child: Icon(Icons.dns_rounded, size: 19, color: t.primary),
                  ),
                  const SizedBox(width: 14),
                  Expanded(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text(
                          'OpenList 服务连接',
                          style: RwTypography.bodyMd(
                            t.onSurface,
                            weight: FontWeight.w500,
                          ),
                        ),
                        Text(
                          '登录即自动保存并发现海报墙索引与 /音乐 目录',
                          style: RwTypography.bodySm(t.onSurfaceVariant),
                        ),
                      ],
                    ),
                  ),
                  const SizedBox(width: 12),
                  RwPillBadge(
                    leading: RwStatusDot(online: configured, size: 7),
                    label: _statusBadgeLabel(configured),
                    isMono: false,
                    foregroundColor:
                        configured ? t.statusOnline : t.onSurfaceVariant,
                    backgroundColor: configured
                        ? t.statusOnline.withValues(alpha: 0.12)
                        : t.surfaceContainerHigh.withValues(alpha: 0.6),
                    borderColor: configured
                        ? t.statusOnline.withValues(alpha: 0.24)
                        : t.rimBorder,
                  ),
                ],
              ),
              const SizedBox(height: 16),

              // 3 个核心输入框：服务器地址 / 用户名 / 密码
              TextField(
                key: const ValueKey<String>('openlist-url-field'),
                controller: _urlCtrl,
                decoration: const InputDecoration(
                  labelText: '服务器地址',
                  hintText: 'https://drive.example.com',
                ),
                onSubmitted: (_) => _submitting ? null : _loginAndSave(),
              ),
              const SizedBox(height: 12),
              Row(
                children: [
                  Expanded(
                    child: TextField(
                      key: const ValueKey<String>('openlist-user-field'),
                      controller: _userCtrl,
                      decoration: const InputDecoration(
                        labelText: '用户名',
                        hintText: 'tv / admin',
                      ),
                      onSubmitted: (_) => _submitting ? null : _loginAndSave(),
                    ),
                  ),
                  const SizedBox(width: 12),
                  Expanded(
                    child: TextField(
                      key: const ValueKey<String>('openlist-pass-field'),
                      controller: _passCtrl,
                      obscureText: _obscurePass,
                      decoration: InputDecoration(
                        labelText: '密码',
                        suffixIcon: IconButton(
                          tooltip: _obscurePass ? '显示密码' : '隐藏密码',
                          icon: Icon(
                            _obscurePass
                                ? Icons.visibility_outlined
                                : Icons.visibility_off_outlined,
                            size: 18,
                          ),
                          onPressed: () =>
                              setState(() => _obscurePass = !_obscurePass),
                        ),
                      ),
                      onSubmitted: (_) => _submitting ? null : _loginAndSave(),
                    ),
                  ),
                ],
              ),

              if (_statusMessage != null) ...[
                const SizedBox(height: 12),
                _InlineStatusBanner(
                  message: _statusMessage!,
                  ok: _statusOk,
                ),
              ],

              const SizedBox(height: 16),
              // 底部操作栏：左侧轻量次按钮，右侧单一主按钮「登录并保存」
              Wrap(
                spacing: RwSpacing.sm,
                runSpacing: RwSpacing.sm,
                alignment: WrapAlignment.spaceBetween,
                crossAxisAlignment: WrapCrossAlignment.center,
                children: [
                  Wrap(
                    spacing: RwSpacing.xs,
                    runSpacing: RwSpacing.xs,
                    children: [
                      TextButton.icon(
                        onPressed: _openTransferDialog,
                        icon: Icon(
                          Icons.qr_code_2_rounded,
                          size: 17,
                          color: t.onSurfaceVariant,
                        ),
                        label: Text(
                          '离线导入/导出',
                          style: RwTypography.labelMd(t.onSurfaceVariant),
                        ),
                      ),
                      if (configured)
                        TextButton.icon(
                          onPressed: _clearConnection,
                          icon: Icon(
                            Icons.delete_outline_rounded,
                            size: 17,
                            color: t.onSurfaceVariant,
                          ),
                          label: Text(
                            '清除配置',
                            style: RwTypography.labelMd(t.onSurfaceVariant),
                          ),
                        ),
                    ],
                  ),
                  FilledButton.icon(
                    key: const ValueKey<String>('openlist-login-save-btn'),
                    onPressed: _submitting ? null : _loginAndSave,
                    icon: _submitting
                        ? SizedBox(
                            width: 14,
                            height: 14,
                            child: CircularProgressIndicator(
                              strokeWidth: 2,
                              color: t.onPrimary,
                            ),
                          )
                        : const Icon(Icons.login_rounded, size: 17),
                    label: Text(_submitting ? '连接中...' : '登录并保存'),
                  ),
                ],
              ),
            ],
          ),
        ),

        const SizedBox(height: RwSpacing.sm),

        // 默认折叠的「高级设置」面板（零 1px 硬实线，仅以柔和色阶与留白分层）
        Container(
          decoration: BoxDecoration(
            color: t.surfaceContainerLow.withValues(alpha: t.isDark ? 0.66 : 0.86),
            borderRadius: BorderRadius.circular(RwRadii.lg),
          ),
          clipBehavior: Clip.antiAlias,
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              InkWell(
                key: const ValueKey<String>('advanced-settings-toggle'),
                onTap: () {
                  setState(() => _advancedExpanded = !_advancedExpanded);
                },
                borderRadius: BorderRadius.circular(RwRadii.lg),
                hoverColor: t.hoverFill,
                child: Padding(
                  padding: const EdgeInsets.symmetric(
                    horizontal: 18,
                    vertical: 14,
                  ),
                  child: Row(
                    children: [
                      Container(
                        width: 32,
                        height: 32,
                        decoration: BoxDecoration(
                          color: t.surfaceContainerHigh
                              .withValues(alpha: t.isDark ? 0.65 : 0.85),
                          borderRadius: BorderRadius.circular(RwRadii.base),
                        ),
                        child: Icon(
                          Icons.tune_rounded,
                          size: 17,
                          color: t.onSurfaceVariant,
                        ),
                      ),
                      const SizedBox(width: 12),
                      Expanded(
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            Text(
                              '高级设置',
                              style: RwTypography.bodyMd(
                                t.onSurface,
                                weight: FontWeight.w500,
                              ),
                            ),
                            Text(
                              '连接参数 · 海报墙索引',
                              style: RwTypography.bodySm(t.onSurfaceVariant),
                            ),
                          ],
                        ),
                      ),
                      AnimatedRotation(
                        turns: _advancedExpanded ? 0.5 : 0.0,
                        duration: const Duration(milliseconds: 180),
                        curve: Curves.easeOut,
                        child: Icon(
                          Icons.expand_more_rounded,
                          color: t.onSurfaceVariant,
                        ),
                      ),
                    ],
                  ),
                ),
              ),
              AnimatedCrossFade(
                duration: const Duration(milliseconds: 200),
                sizeCurve: Curves.easeOutCubic,
                crossFadeState: _advancedExpanded
                    ? CrossFadeState.showSecond
                    : CrossFadeState.showFirst,
                firstChild: const SizedBox.shrink(),
                secondChild: Padding(
                  padding: const EdgeInsets.fromLTRB(18, 2, 18, 18),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.stretch,
                    children: [
                      // 1. 连接高级项
                      _AdvancedGroup(
                        title: '连接高级项',
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.stretch,
                          children: [
                            Row(
                              children: [
                                Expanded(
                                  child: DropdownButtonFormField<SourceMode>(
                                    initialValue: _mode,
                                    isExpanded: true,
                                    decoration: const InputDecoration(
                                      labelText: '协议模式',
                                    ),
                                    items: const [
                                      DropdownMenuItem(
                                        value: SourceMode.openlistApi,
                                        child: Text(
                                          'OpenList 原生 API',
                                          maxLines: 1,
                                          overflow: TextOverflow.ellipsis,
                                        ),
                                      ),
                                      DropdownMenuItem(
                                        value: SourceMode.webdav,
                                        child: Text(
                                          'WebDAV 302',
                                          maxLines: 1,
                                          overflow: TextOverflow.ellipsis,
                                        ),
                                      ),
                                    ],
                                    onChanged: (v) {
                                      if (v != null) setState(() => _mode = v);
                                    },
                                  ),
                                ),
                                const SizedBox(width: 12),
                                Expanded(
                                  child: DropdownButtonFormField<int>(
                                    initialValue: _bypassSystemProxy == null
                                        ? 0
                                        : (_bypassSystemProxy! ? 1 : 2),
                                    isExpanded: true,
                                    decoration: const InputDecoration(
                                      labelText: '代理分流策略',
                                    ),
                                    items: const [
                                      DropdownMenuItem(
                                        value: 0,
                                        child: Text(
                                          '自动',
                                          maxLines: 1,
                                          overflow: TextOverflow.ellipsis,
                                        ),
                                      ),
                                      DropdownMenuItem(
                                        value: 1,
                                        child: Text(
                                          '强制绕过系统代理',
                                          maxLines: 1,
                                          overflow: TextOverflow.ellipsis,
                                        ),
                                      ),
                                      DropdownMenuItem(
                                        value: 2,
                                        child: Text(
                                          '允许走系统代理',
                                          maxLines: 1,
                                          overflow: TextOverflow.ellipsis,
                                        ),
                                      ),
                                    ],
                                    onChanged: (v) {
                                      setState(() {
                                        _bypassSystemProxy = v == 0
                                            ? null
                                            : (v == 1 ? true : false);
                                      });
                                    },
                                  ),
                                ),
                              ],
                            ),
                            const SizedBox(height: 12),
                            TextField(
                              controller: _rootCtrl,
                              decoration: const InputDecoration(
                                labelText: '根目录路径',
                                hintText: '/',
                              ),
                            ),
                            if (_mode == SourceMode.openlistApi) ...[
                              const SizedBox(height: 12),
                              Row(
                                children: [
                                  Expanded(
                                    child: TextField(
                                      controller: _otpCtrl,
                                      decoration: const InputDecoration(
                                        labelText: '2FA 验证码 otp_code（可选）',
                                      ),
                                    ),
                                  ),
                                  const SizedBox(width: 12),
                                  Expanded(
                                    child: TextField(
                                      controller: _tokenCtrl,
                                      obscureText: _obscureJwt,
                                      decoration: InputDecoration(
                                        labelText: '手动 JWT Token（留空自动获取）',
                                        suffixIcon: IconButton(
                                          tooltip:
                                              _obscureJwt ? '显示令牌' : '隐藏令牌',
                                          icon: Icon(
                                            _obscureJwt
                                                ? Icons.visibility_outlined
                                                : Icons.visibility_off_outlined,
                                            size: 18,
                                          ),
                                          onPressed: () => setState(
                                            () => _obscureJwt = !_obscureJwt,
                                          ),
                                        ),
                                      ),
                                    ),
                                  ),
                                ],
                              ),
                            ],
                          ],
                        ),
                      ),
                      const SizedBox(height: RwSpacing.md),

                      // 2. 海报墙高级项
                      _AdvancedGroup(
                        title: '海报墙高级项',
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.stretch,
                          children: [
                            TextField(
                              key: const ValueKey<String>(
                                'advanced-catalog-url-field',
                              ),
                              controller: _catalogUrlCtrl,
                              decoration: const InputDecoration(
                                labelText: '自定义索引 JSON 地址（留空即自动发现）',
                                hintText:
                                    'https://catalog.example.com/rw_catalog.json',
                              ),
                            ),
                            const SizedBox(height: 12),
                            TextField(
                              controller: _catalogTokenCtrl,
                              obscureText: _obscureCatalogToken,
                              decoration: InputDecoration(
                                labelText: '独立 Bearer Token（留空即复用 OpenList JWT）',
                                suffixIcon: IconButton(
                                  tooltip: _obscureCatalogToken
                                      ? '显示令牌'
                                      : '隐藏令牌',
                                  icon: Icon(
                                    _obscureCatalogToken
                                        ? Icons.visibility_outlined
                                        : Icons.visibility_off_outlined,
                                    size: 18,
                                  ),
                                  onPressed: () => setState(
                                    () => _obscureCatalogToken =
                                        !_obscureCatalogToken,
                                  ),
                                ),
                              ),
                            ),
                            const SizedBox(height: 12),
                            Wrap(
                              spacing: RwSpacing.sm,
                              runSpacing: RwSpacing.sm,
                              alignment: WrapAlignment.spaceBetween,
                              crossAxisAlignment: WrapCrossAlignment.center,
                              children: [
                                Text(
                                  '索引来源：${_sourceLabel(widget.catalogSourceKind)}'
                                  '${widget.catalogItemCount > 0 ? "（${widget.catalogItemCount} 部）" : ""}'
                                  ' · 上次同步：${_formatSyncTime(widget.catalogSyncedAt)}',
                                  style: RwTypography.bodySm(t.onSurfaceVariant),
                                ),
                                FilledButton.tonalIcon(
                                  onPressed: syncing
                                      ? null
                                      : _handleManualCatalogSync,
                                  icon: syncing
                                      ? const SizedBox(
                                          width: 14,
                                          height: 14,
                                          child: CircularProgressIndicator(
                                            strokeWidth: 2,
                                          ),
                                        )
                                      : const Icon(
                                          Icons.sync_rounded,
                                          size: 16,
                                        ),
                                  label: const Text('手动同步'),
                                  style: FilledButton.styleFrom(
                                    backgroundColor: t.primary.withValues(
                                      alpha: t.isDark ? 0.16 : 0.12,
                                    ),
                                    foregroundColor: t.primary,
                                  ),
                                ),
                              ],
                            ),
                          ],
                        ),
                      ),

                      if (_advancedStatusMessage != null) ...[
                        const SizedBox(height: 12),
                        _InlineStatusBanner(
                          message: _advancedStatusMessage!,
                          ok: _advancedStatusOk,
                        ),
                      ],

                      const SizedBox(height: 14),
                      Align(
                        alignment: Alignment.centerRight,
                        child: FilledButton.icon(
                          onPressed:
                              _savingAdvanced ? null : _saveAdvancedSettings,
                          icon: _savingAdvanced
                              ? SizedBox(
                                  width: 14,
                                  height: 14,
                                  child: CircularProgressIndicator(
                                    strokeWidth: 2,
                                    color: t.onPrimary,
                                  ),
                                )
                              : const Icon(Icons.save_outlined, size: 17),
                          label: Text(_savingAdvanced ? '保存中...' : '保存高级设置'),
                        ),
                      ),
                    ],
                  ),
                ),
              ),
            ],
          ),
        ),
      ],
    );
  }
}

class _AdvancedGroup extends StatelessWidget {
  final String title;
  final Widget child;

  const _AdvancedGroup({
    required this.title,
    required this.child,
  });

  @override
  Widget build(BuildContext context) {
    final t = context.rwTokens;
    return Container(
      padding: const EdgeInsets.all(14),
      decoration: BoxDecoration(
        color: t.surfaceContainerHigh.withValues(alpha: t.isDark ? 0.34 : 0.48),
        borderRadius: BorderRadius.circular(RwRadii.md),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Text(
            title,
            style: RwTypography.labelMd(t.onSurfaceVariant),
          ),
          const SizedBox(height: 10),
          child,
        ],
      ),
    );
  }
}

class _InlineStatusBanner extends StatelessWidget {
  final String message;
  final bool ok;

  const _InlineStatusBanner({
    required this.message,
    required this.ok,
  });

  @override
  Widget build(BuildContext context) {
    final t = context.rwTokens;
    final accent = ok ? t.statusOnline : t.error;
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
      decoration: BoxDecoration(
        color: accent.withValues(alpha: 0.12),
        borderRadius: BorderRadius.circular(RwRadii.md),
      ),
      child: Text(
        message,
        style: RwTypography.bodySm(accent),
      ),
    );
  }
}
