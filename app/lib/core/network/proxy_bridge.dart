import 'dart:convert';
import 'dart:ffi';
import 'dart:io';

import 'package:ffi/ffi.dart';
import '../../models/source_config.dart';

typedef _StartNative = Pointer<Utf8> Function(Pointer<Utf8>);
typedef _StartDart = Pointer<Utf8> Function(Pointer<Utf8>);

typedef _RegisterNative = Pointer<Utf8> Function(Pointer<Utf8>);
typedef _RegisterDart = Pointer<Utf8> Function(Pointer<Utf8>);

typedef _DiagNative = Pointer<Utf8> Function();
typedef _DiagDart = Pointer<Utf8> Function();

typedef _StopNative = Void Function();
typedef _StopDart = void Function();

typedef _FreeNative = Void Function(Pointer<Utf8>);
typedef _FreeDart = void Function(Pointer<Utf8>);

/// Rust `core-proxy` 动态库 FFI 桥接层（Windows / Android / iOS 通用）。
class ProxyBridge {
  late final DynamicLibrary _lib;
  late final _StartDart _start;
  late final _RegisterDart _register;
  late final _DiagDart _getDiagnostics;
  late final _StopDart _stop;
  late final _FreeDart _freeString;

  bool _started = false;
  int? _port;

  ProxyBridge({String? libraryPath}) {
    _lib = _openLibrary(libraryPath);
    _start = _lib.lookupFunction<_StartNative, _StartDart>('rw_proxy_start');
    _register = _lib.lookupFunction<_RegisterNative, _RegisterDart>('rw_proxy_register_media');
    _getDiagnostics = _lib.lookupFunction<_DiagNative, _DiagDart>('rw_proxy_get_diagnostics');
    _stop = _lib.lookupFunction<_StopNative, _StopDart>('rw_proxy_stop');
    _freeString = _lib.lookupFunction<_FreeNative, _FreeDart>('rw_proxy_free_string');
  }

  bool get isStarted => _started;
  int? get port => _port;

  static DynamicLibrary _openLibrary(String? customPath) {
    if (customPath != null && customPath.isNotEmpty) {
      return DynamicLibrary.open(customPath);
    }
    if (Platform.isWindows) {
      return DynamicLibrary.open('core_proxy.dll');
    }
    if (Platform.isAndroid || Platform.isLinux) {
      return DynamicLibrary.open('libcore_proxy.so');
    }
    if (Platform.isMacOS) {
      return DynamicLibrary.open('libcore_proxy.dylib');
    }
    // iOS 静态链接至主二进制
    return DynamicLibrary.process();
  }

  /// 启动本地 127.0.0.1 分片代理，返回监听端口号。
  int start(ProxyRuntimeConfig config) {
    final cfgPtr = jsonEncode(config.toJson()).toNativeUtf8();
    try {
      final rawPtr = _start(cfgPtr);
      final res = _consumeJson(rawPtr);
      if (res['ok'] != true) {
        throw StateError('Failed to start core-proxy: ${res['error']}');
      }
      _started = true;
      _port = (res['port'] as num).toInt();
      return _port!;
    } finally {
      malloc.free(cfgPtr);
    }
  }

  /// 注册一个待播放媒体，返回可直接传给播放器内核的本地流 URL。
  String registerOpenListMedia({
    required OpenListSource source,
    required String filePath,
    String? fileName,
    String? otpCode,
    String? filePassword,
    int? knownSize,
    String? contentType,
  }) {
    final resolvedName = (fileName != null && fileName.trim().isNotEmpty)
        ? fileName.trim()
        : filePath.split('/').where((s) => s.isNotEmpty).lastOrNull;
    final sourcePayload = source.mode == SourceMode.openlistApi
        ? {
            'mode': 'openlist_api',
            'base_url': source.baseUrl,
            'file_path': filePath,
            if (source.token != null) 'token': source.token,
            if (source.username != null) 'username': source.username,
            if (source.password != null) 'password': source.password,
            if (otpCode != null && otpCode.isNotEmpty) 'otp_code': otpCode,
            if (filePassword != null) 'file_password': filePassword,
          }
        : {
            'mode': 'webdav',
            'url': '${source.baseUrl.replaceAll(RegExp(r'/$'), '')}$filePath',
            if (source.username != null) 'username': source.username,
            if (source.password != null) 'password': source.password,
          };

    final reqPayload = {
      'source': sourcePayload,
      if (resolvedName != null && resolvedName.isNotEmpty)
        'file_name': resolvedName,
      if (knownSize != null) 'known_size': knownSize,
      if (contentType != null) 'content_type': contentType,
      if (source.bypassSystemProxy != null)
        'bypass_system_proxy': source.bypassSystemProxy,
    };

    final ptr = jsonEncode(reqPayload).toNativeUtf8();
    try {
      final rawPtr = _register(ptr);
      final res = _consumeJson(rawPtr);
      if (res['ok'] != true) {
        throw StateError('Failed to register media: ${res['error']}');
      }
      return res['stream_url'] as String;
    } finally {
      malloc.free(ptr);
    }
  }

  /// 拉取当前实时诊断快照。
  DiagnosticsSnapshot getDiagnostics() {
    if (!_started) return const DiagnosticsSnapshot();
    final rawPtr = _getDiagnostics();
    final map = _consumeJson(rawPtr);
    return DiagnosticsSnapshot.fromJson(map);
  }

  /// 停止代理并释放端口。
  void stop() {
    if (_started) {
      _stop();
      _started = false;
      _port = null;
    }
  }

  Map<String, dynamic> _consumeJson(Pointer<Utf8> ptr) {
    try {
      final text = ptr.toDartString();
      return jsonDecode(text) as Map<String, dynamic>;
    } finally {
      _freeString(ptr);
    }
  }
}
