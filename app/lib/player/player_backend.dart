/// 播放器后端抽象接口：
/// - Windows 桌面端默认由 `mpv_kit_video` (`libmpv` 零拷贝纹理直出) 实现，统一支持 4K HEVC/HDR/DoVi 硬解、TrueHD/DTS-HD 与 ASS/PGS 字幕；
/// - 预留扩展点：
///   - Android TV 端允许在特定芯片盒子上无缝切换原生 `Media3 (ExoPlayer)`。

class MediaTrackInfo {
  final String id;
  final String title;
  final String language;
  final String codec;
  final bool isDefault;
  final bool isForced;
  final bool isHearingImpaired;
  final bool isExternal;
  final String externalFilename;

  const MediaTrackInfo({
    required this.id,
    required this.title,
    required this.language,
    this.codec = '',
    this.isDefault = false,
    this.isForced = false,
    this.isHearingImpaired = false,
    this.isExternal = false,
    this.externalFilename = '',
  });
}

abstract class PlayerBackend {
  Stream<Duration> get positionStream;
  Stream<Duration> get durationStream;
  Stream<bool> get playingStream;
  Stream<bool> get bufferingStream;
  Stream<double> get volumeStream;

  Future<void> open(String localStreamUrl, {Duration? startPosition});
  Future<void> play();
  Future<void> pause();
  Future<void> seek(Duration position);
  Future<void> setRate(double rate);
  Future<void> setVolume(double volume);

  Future<List<MediaTrackInfo>> getAudioTracks();
  Future<void> selectAudioTrack(String trackId);

  Future<List<MediaTrackInfo>> getSubtitleTracks();
  Future<void> selectSubtitleTrack(String trackId);
  Future<void> loadExternalSubtitle(
    String urlOrPath, {
    String? title,
    String? language,
  });

  Future<void> dispose();
}
