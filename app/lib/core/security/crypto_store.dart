import 'dart:convert';
import 'dart:io';
import 'dart:math';
import 'dart:typed_data';

import 'package:cryptography/cryptography.dart';
import '../../models/source_config.dart';

/// 离线导入/导出完整连接包（单一 OpenList 连接 + 可选海报墙索引配置，不含本地历史/收藏）。
class ConnectionExportBundle {
  final OpenListSource connection;
  final String catalogUrl;
  final String catalogToken;

  const ConnectionExportBundle({
    required this.connection,
    this.catalogUrl = '',
    this.catalogToken = '',
  });
}

/// 离线加密配置编解码器：
/// JSON -> zlib 压缩 -> PBKDF2-HMAC-SHA256 派生密钥 -> AES-256-GCM 加密 -> Base64Url。
/// 用于零第三方账号跨端导入导出（剪贴板短串或静态二维码）。
class CryptoStore {
  static const int _pbkdf2Iterations = 100000;
  static const int _saltBytes = 16;
  static const int _nonceBytes = 12;
  static const int _macBytes = 16;

  final AesGcm _cipher = AesGcm.with256bits();
  final Pbkdf2 _kdf = Pbkdf2(
    macAlgorithm: Hmac.sha256(),
    iterations: _pbkdf2Iterations,
    bits: 256,
  );

  /// 将单一 OpenList 服务连接配置（及可选海报墙索引地址/令牌）加密导出为离线导入短串。
  Future<String> exportConnectionBundle({
    required OpenListSource connection,
    required String passphrase,
    String catalogUrl = '',
    String catalogToken = '',
  }) async {
    final trimmedCatalogUrl = catalogUrl.trim();
    final trimmedCatalogToken = catalogToken.trim();
    final jsonBytes = utf8.encode(
      jsonEncode({
        'v': 2,
        'connection': connection.toJson(),
        if (trimmedCatalogUrl.isNotEmpty) 'catalog_url': trimmedCatalogUrl,
        if (trimmedCatalogToken.isNotEmpty)
          'catalog_token': trimmedCatalogToken,
      }),
    );
    final compressed = zlib.encode(jsonBytes);

    final salt = _randomBytes(_saltBytes);
    final nonce = _randomBytes(_nonceBytes);
    final secretKey = await _kdf.deriveKeyFromPassword(
      password: passphrase,
      nonce: salt,
    );

    final box = await _cipher.encrypt(
      compressed,
      secretKey: secretKey,
      nonce: nonce,
    );

    // 拼接格式: [salt(16)] + [nonce(12)] + [mac(16)] + [ciphertext]
    final packed = BytesBuilder()
      ..add(salt)
      ..add(nonce)
      ..add(box.mac.bytes)
      ..add(box.cipherText);

    final encoded = base64UrlEncode(packed.toBytes());
    return 'rwplayer://import?v=2&d=$encoded';
  }

  /// 解析并解密离线导入短串，还原完整连接配置与可选海报墙索引配置。
  Future<ConnectionExportBundle> importConnectionBundleFull({
    required String bundleUri,
    required String passphrase,
  }) async {
    final uri = Uri.parse(bundleUri.trim());
    if (uri.scheme != 'rwplayer' || uri.host != 'import') {
      throw const FormatException('Invalid RW Player config URI');
    }
    final dataParam = uri.queryParameters['d'];
    if (dataParam == null || dataParam.isEmpty) {
      throw const FormatException('Missing encrypted payload');
    }

    final raw = base64Url.decode(base64Url.normalize(dataParam));
    const headerLen = _saltBytes + _nonceBytes + _macBytes;
    if (raw.length <= headerLen) {
      throw const FormatException('Corrupted config payload');
    }

    final salt = raw.sublist(0, _saltBytes);
    final nonce = raw.sublist(_saltBytes, _saltBytes + _nonceBytes);
    final macBytes = raw.sublist(_saltBytes + _nonceBytes, headerLen);
    final cipherText = raw.sublist(headerLen);

    final secretKey = await _kdf.deriveKeyFromPassword(
      password: passphrase,
      nonce: salt,
    );

    final compressed = await _cipher.decrypt(
      SecretBox(cipherText, nonce: nonce, mac: Mac(macBytes)),
      secretKey: secretKey,
    );

    final jsonText = utf8.decode(zlib.decode(compressed));
    final decoded = jsonDecode(jsonText) as Map<String, dynamic>;
    final catalogUrl = (decoded['catalog_url'] as String?)?.trim() ?? '';
    final catalogToken = (decoded['catalog_token'] as String?)?.trim() ?? '';

    final connMap = decoded['connection'];
    if (connMap is Map<String, dynamic>) {
      return ConnectionExportBundle(
        connection: OpenListSource.fromJson(connMap),
        catalogUrl: catalogUrl,
        catalogToken: catalogToken,
      );
    }
    final list = (decoded['sources'] as List<dynamic>? ?? []);
    if (list.isEmpty) {
      throw const FormatException('配置码中未包含有效的 OpenList 连接信息');
    }
    return ConnectionExportBundle(
      connection: OpenListSource.fromJson(list.first as Map<String, dynamic>),
      catalogUrl: catalogUrl,
      catalogToken: catalogToken,
    );
  }

  /// 解析并解密离线导入短串，还原单一 OpenList 连接配置（兼容旧版 `v=1` 的 `sources.first`）。
  Future<OpenListSource> importConnectionBundle({
    required String bundleUri,
    required String passphrase,
  }) async {
    final full = await importConnectionBundleFull(
      bundleUri: bundleUri,
      passphrase: passphrase,
    );
    return full.connection;
  }

  /// 兼容旧调用：将连接列表首项作为单一连接导出。
  Future<String> exportSourcesBundle({
    required List<OpenListSource> sources,
    required String passphrase,
  }) {
    if (sources.isEmpty) {
      throw ArgumentError('OpenList 连接配置为空，无法导出');
    }
    return exportConnectionBundle(
      connection: sources.first,
      passphrase: passphrase,
    );
  }

  /// 兼容旧调用：解密并返回单元素连接列表。
  Future<List<OpenListSource>> importSourcesBundle({
    required String bundleUri,
    required String passphrase,
  }) async {
    final conn = await importConnectionBundle(
      bundleUri: bundleUri,
      passphrase: passphrase,
    );
    return [conn];
  }

  /// 生成 256-bit 随机本地密钥（Base64Url 编码）。
  String generateLocalKeyBase64() => base64UrlEncode(_randomBytes(32));

  /// 使用本地 256-bit 密钥加密任意 JSON 对象并 zlib 压缩后落盘。
  Future<Uint8List> encryptLocalJson({
    required Map<String, dynamic> payload,
    required String keyBase64,
  }) async {
    final keyBytes = base64Url.decode(base64Url.normalize(keyBase64.trim()));
    final compressed = zlib.encode(utf8.encode(jsonEncode(payload)));
    final nonce = _randomBytes(_nonceBytes);
    final box = await _cipher.encrypt(
      compressed,
      secretKey: SecretKey(keyBytes),
      nonce: nonce,
    );
    final packed = BytesBuilder()
      ..add(nonce)
      ..add(box.mac.bytes)
      ..add(box.cipherText);
    return packed.toBytes();
  }

  /// 解密本地落盘加密数据为 JSON Map。
  Future<Map<String, dynamic>> decryptLocalJson({
    required Uint8List raw,
    required String keyBase64,
  }) async {
    const headerLen = _nonceBytes + _macBytes;
    if (raw.length <= headerLen) {
      throw const FormatException('Corrupted local vault file');
    }
    final keyBytes = base64Url.decode(base64Url.normalize(keyBase64.trim()));
    final nonce = raw.sublist(0, _nonceBytes);
    final macBytes = raw.sublist(_nonceBytes, headerLen);
    final cipherText = raw.sublist(headerLen);
    final compressed = await _cipher.decrypt(
      SecretBox(cipherText, nonce: nonce, mac: Mac(macBytes)),
      secretKey: SecretKey(keyBytes),
    );
    return jsonDecode(utf8.decode(zlib.decode(compressed))) as Map<String, dynamic>;
  }

  Uint8List _randomBytes(int length) {
    final rng = Random.secure();
    return Uint8List.fromList(List<int>.generate(length, (_) => rng.nextInt(256)));
  }
}
