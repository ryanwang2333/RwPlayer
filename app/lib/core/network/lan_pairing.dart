import 'dart:async';
import 'dart:convert';
import 'dart:io';
import 'dart:math';

import '../../models/source_config.dart';

/// Android TV 局域网扫码配对临时 HTTP 接收服务。
/// 仅在配对窗口内开启（默认 3 分钟）并校验一次性 6 位 PIN 码；
/// 手机无需安装额外 App，直接用系统浏览器扫码即可向电视推送 OpenList 配置。
class LanPairingSession {
  final String pin;
  final int port;
  final String localIp;
  final String pairingPath;
  final Future<List<OpenListSource>> onReceived;
  final Future<void> Function() close;

  const LanPairingSession({
    required this.pin,
    required this.port,
    required this.localIp,
    required this.pairingPath,
    required this.onReceived,
    required this.close,
  });

  String get qrContent => 'http://$localIp:$port$pairingPath';
}

class LanPairingService {
  static const Duration defaultTtl = Duration(minutes: 3);

  Future<LanPairingSession> startSession({Duration ttl = defaultTtl}) async {
    final pin = _generatePin();
    final localIp = await _detectLanIpv4();
    final server = await HttpServer.bind(InternetAddress.anyIPv4, 0);
    final completer = Completer<List<OpenListSource>>();
    final pairingPath = '/pair?pin=$pin';

    Timer? autoCloseTimer;
    Future<void> shutdown() async {
      autoCloseTimer?.cancel();
      await server.close(force: true);
    }

    autoCloseTimer = Timer(ttl, () async {
      if (!completer.isCompleted) {
        completer.completeError(TimeoutException('LAN pairing session expired'));
      }
      await shutdown();
    });

    server.listen((HttpRequest req) async {
      try {
        if (req.uri.path != '/pair') {
          req.response.statusCode = HttpStatus.notFound;
          await req.response.close();
          return;
        }

        final reqPin = req.uri.queryParameters['pin'];
        if (reqPin != pin) {
          req.response.statusCode = HttpStatus.forbidden;
          req.response.write('Invalid PIN');
          await req.response.close();
          return;
        }

        if (req.method == 'GET') {
          req.response.headers.contentType = ContentType.html;
          req.response.write(_buildMobileUploadHtml(pin));
          await req.response.close();
          return;
        }

        if (req.method == 'POST') {
          final body = await utf8.decoder.bind(req).join();
          final parsed = jsonDecode(body);
          final List<OpenListSource> sources;
          if (parsed is List) {
            sources = parsed
                .map((e) => OpenListSource.fromJson(e as Map<String, dynamic>))
                .toList();
          } else if (parsed is Map<String, dynamic> && parsed['sources'] is List) {
            sources = (parsed['sources'] as List)
                .map((e) => OpenListSource.fromJson(e as Map<String, dynamic>))
                .toList();
          } else {
            sources = [OpenListSource.fromJson(parsed as Map<String, dynamic>)];
          }

          req.response.statusCode = HttpStatus.ok;
          req.response.write('OK');
          await req.response.close();

          if (!completer.isCompleted) {
            completer.complete(sources);
          }
          await shutdown();
          return;
        }

        req.response.statusCode = HttpStatus.methodNotAllowed;
        await req.response.close();
      } catch (e) {
        req.response.statusCode = HttpStatus.badRequest;
        req.response.write('Error: $e');
        await req.response.close();
      }
    });

    return LanPairingSession(
      pin: pin,
      port: server.port,
      localIp: localIp,
      pairingPath: pairingPath,
      onReceived: completer.future,
      close: shutdown,
    );
  }

  String _generatePin() {
    final rng = Random.secure();
    return List.generate(6, (_) => rng.nextInt(10)).join();
  }

  Future<String> _detectLanIpv4() async {
    final interfaces = await NetworkInterface.list(type: InternetAddressType.IPv4);
    for (final iface in interfaces) {
      for (final addr in iface.addresses) {
        if (!addr.isLoopback) {
          return addr.address;
        }
      }
    }
    return '127.0.0.1';
  }

  String _buildMobileUploadHtml(String pin) => '''
<!doctype html>
<html lang="zh-CN">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width,initial-scale=1" />
  <title>RW Player TV 扫码配对</title>
  <style>
    body { font-family: system-ui, sans-serif; max-width: 520px; margin: 24px auto; padding: 0 16px; background: #111; color: #eee; }
    input, select, button { width: 100%; padding: 10px; margin: 6px 0 14px; border-radius: 8px; border: 1px solid #333; background: #1e1e1e; color: #fff; box-sizing: border-box; }
    button { background: #2563eb; border: none; font-weight: 600; cursor: pointer; }
  </style>
</head>
<body>
  <h2>推送 OpenList 配置到电视</h2>
  <label>名称</label><input id="name" value="我的 OpenList" />
  <label>模式</label>
  <select id="mode"><option value="openlist_api">OpenList 原生 API (推荐)</option><option value="webdav">WebDAV 302</option></select>
  <label>OpenList 地址</label><input id="baseUrl" placeholder="https://your-openlist.example" />
  <label>账号 (可选)</label><input id="user" />
  <label>密码 (可选)</label><input id="pass" type="password" />
  <label>Token (可选，优先于账号密码)</label><input id="token" />
  <button onclick="send()">发送到电视</button>
  <p id="status"></p>
  <script>
    async function send() {
      const payload = {
        id: 'tv-' + Date.now(),
        name: document.getElementById('name').value,
        mode: document.getElementById('mode').value,
        base_url: document.getElementById('baseUrl').value.trim(),
        username: document.getElementById('user').value || null,
        password: document.getElementById('pass').value || null,
        token: document.getElementById('token').value || null,
        root_path: '/'
      };
      const resp = await fetch('/pair?pin=$pin', { method: 'POST', headers: {'Content-Type':'application/json'}, body: JSON.stringify(payload) });
      document.getElementById('status').innerText = resp.ok ? '已成功推送到电视！' : ('发送失败: ' + await resp.text());
    }
  </script>
</body>
</html>
''';
}
