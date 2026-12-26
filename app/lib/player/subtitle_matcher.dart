import '../core/openlist_api.dart';
import '../models/source_config.dart';
import '../player/player_backend.dart';

/// 自动选轨结果：三选一（内嵌轨道 ID / 同目录外挂字幕 / 关闭）。
class SubtitlePickResult {
  final String? embeddedTrackId;
  final OpenListEntry? externalSubtitle;
  final bool disableSubtitle;

  const SubtitlePickResult.embedded(this.embeddedTrackId)
      : externalSubtitle = null,
        disableSubtitle = false;

  const SubtitlePickResult.external(this.externalSubtitle)
      : embeddedTrackId = null,
        disableSubtitle = false;

  const SubtitlePickResult.none()
      : embeddedTrackId = null,
        externalSubtitle = null,
        disableSubtitle = true;
}

/// 统一打分候选项（外挂与内封共用同一套打分排序模型）。
class _ScoredSubtitleCandidate {
  final SubtitlePickResult result;
  final int score;
  final int order;

  const _ScoredSubtitleCandidate({
    required this.result,
    required this.score,
    required this.order,
  });
}

class SubtitleMatcher {
  // === 中文语言码（忽略大小写，统一将 `_` 归一化为 `-` 后按词边界匹配）===
  static const List<String> _chineseLangCodes = [
    'zh',
    'zh-cn',
    'zh-hans',
    'zh-sg',
    'zh-tw',
    'zh-hant',
    'zh-hk',
    'chi',
    'zho',
    'chs',
    'cht',
    'cmn',
    'yue',
    'sc',
    'tc',
    'cn',
  ];

  static const List<String> _simplifiedLangCodes = [
    'zh-hans',
    'zh-cn',
    'zh-sg',
    'chs',
    'sc',
  ];

  static const List<String> _traditionalLangCodes = [
    'zh-hant',
    'zh-tw',
    'zh-hk',
    'cht',
    'tc',
  ];

  // === 中文关键词（子串匹配）===
  static const List<String> _simplifiedChineseWords = [
    '简体',
    '简中',
    '简英',
    '简双',
    '简日',
  ];

  static const List<String> _traditionalChineseWords = [
    '繁体',
    '繁中',
    '繁英',
    '繁日',
    '繁双',
    '正体',
  ];

  static const List<String> _genericChineseWords = [
    '中英',
    '中字',
    '中文',
    '双语',
    '双字',
    '特效',
    '官译',
    '国配',
    '粤语',
  ];

  // === 英文/缩写（必须带词边界匹配，防止误伤 desc/disc/french/watch 等）===
  static const List<String> _simplifiedAsciiTokens = [
    'simplified',
    'chs',
    'zh-hans',
    'zh-cn',
    'zh-sg',
    'gb',
    'sc',
    'chs&eng',
    'chs-eng',
    'sc&en',
  ];

  static const List<String> _traditionalAsciiTokens = [
    'traditional',
    'cht',
    'zh-hant',
    'zh-tw',
    'zh-hk',
    'big5',
    'tc',
    'cht&eng',
    'cht-eng',
    'tc&en',
  ];

  static const List<String> _genericChineseAsciiTokens = [
    'chinese',
    'mandarin',
    'cantonese',
    'zh',
    'chi',
    'zho',
    'cmn',
    'yue',
    'cn',
  ];

  static const List<String> _bilingualChineseWords = [
    '简英',
    '繁英',
    '简双',
    '繁双',
    '简日',
    '繁日',
    '中英',
    '双语',
    '双字',
  ];

  static const List<String> _bilingualAsciiTokens = [
    'chs&eng',
    'cht&eng',
    'chs-eng',
    'cht-eng',
    'sc&en',
    'tc&en',
    'bilingual',
  ];

  // === 英文 / 日文语言识别 ===
  static const List<String> _englishLangCodes = [
    'en',
    'eng',
    'en-us',
    'en-gb',
  ];
  static const List<String> _englishAsciiTokens = [
    'english',
    'eng',
    'en-us',
    'en-gb',
    'en',
  ];
  static const List<String> _englishWords = ['英文', '英语'];

  static const List<String> _japaneseLangCodes = [
    'ja',
    'jpn',
    'jp',
    'ja-jp',
  ];
  static const List<String> _japaneseAsciiTokens = [
    'japanese',
    'jpn',
    'ja-jp',
    'ja',
    'jp',
  ];
  static const List<String> _japaneseWords = ['日文', '日语', '日本語'];

  static const List<String> _foreignLangTokens = [
    'eng',
    'en',
    'english',
    'jpn',
    'ja',
    'jp',
    'japanese',
    'kor',
    'ko',
    'kr',
    'korean',
    'fre',
    'fra',
    'fr',
    'french',
    'ger',
    'deu',
    'de',
    'german',
    'spa',
    'es',
    'spanish',
    'rus',
    'ru',
    'russian',
    'ara',
    'ar',
    'arabic',
    'ita',
    'it',
    'por',
    'pt',
    'dut',
    'nld',
    'nl',
  ];

  static const List<String> _foreignChineseWords = [
    '英文',
    '英语',
    '日文',
    '日语',
    '日本語',
    '韩文',
    '韩语',
    '法文',
    '法语',
    '德文',
    '德语',
    '西班牙文',
    '西班牙语',
    '俄文',
    '俄语',
    '阿拉伯文',
    '阿拉伯语',
    '意大利文',
    '意大利语',
    '葡萄牙文',
    '葡萄牙语',
  ];

  // === 强惩罚非正片字幕 ===
  static const List<String> _forcedAsciiTokens = ['forced', 'force'];
  static const List<String> _forcedWords = ['强制', '招牌'];

  static const List<String> _commentaryAsciiTokens = ['commentary'];
  static const List<String> _commentaryWords = ['评论', '解说', '导评', '花絮'];

  static const List<String> _sdhAsciiTokens = [
    'sdh',
    'hearing impaired',
    'hearing-impaired',
    'cc',
  ];
  static const List<String> _sdhWords = ['听障', '无障碍'];

  static final Map<String, RegExp> _boundaryRegexCache = {};

  /// 统一归一化：小写 + `_` 转 `-`。
  static String _normalize(String raw) => raw.toLowerCase().replaceAll('_', '-');

  /// 使用非字母数字边界替代 `\b`，避免 `_` 被视作单词字符导致 `ep01_sc_sub` 匹配失败，
  /// 同时严格防止 `desc`/`disc`/`french`/`description`/`watch` 被 `sc`/`tc`/`cn` 误伤。
  static bool _hasBoundedToken(String normalizedText, String token) {
    final normToken = _normalize(token);
    final regex = _boundaryRegexCache.putIfAbsent(
      normToken,
      () => RegExp(
        '(?:^|[^a-z0-9])${RegExp.escape(normToken)}(?:\$|[^a-z0-9])',
      ),
    );
    return regex.hasMatch(normalizedText);
  }

  static bool _hasAnyBoundedToken(String normalizedText, List<String> tokens) {
    for (final t in tokens) {
      if (_hasBoundedToken(normalizedText, t)) return true;
    }
    return false;
  }

  static bool _hasAnyWord(String text, List<String> words) {
    for (final w in words) {
      if (text.contains(w)) return true;
    }
    return false;
  }

  static String fileStem(String fileName) {
    final base = fileName.split('/').last.split('\\').last;
    final dot = base.lastIndexOf('.');
    return dot > 0 ? base.substring(0, dot) : base;
  }

  static String fileExtension(String fileName) {
    final base = fileName.split('/').last.split('\\').last;
    final dot = base.lastIndexOf('.');
    return dot >= 0 ? base.substring(dot).toLowerCase() : '';
  }

  /// 判断外挂字幕是否与当前视频同名（如 `Ep01.mkv` 匹配 `Ep01.chs.ass` / `Ep01.srt`）。
  static bool isSameNameSubtitle({
    required String videoFileName,
    required String subtitleFileName,
  }) {
    final vStem = fileStem(videoFileName).toLowerCase();
    final sStem = fileStem(subtitleFileName).toLowerCase();
    if (vStem.isEmpty || sStem.isEmpty) return false;
    if (sStem == vStem) return true;
    return sStem.startsWith('$vStem.') ||
        sStem.startsWith('${vStem}_') ||
        sStem.startsWith('$vStem-') ||
        sStem.startsWith('$vStem ');
  }

  static List<String> _tokenize(String raw) {
    return _normalize(raw)
        .split(RegExp(r'[\s._\-\[\]()（）,&+]+'))
        .where((t) => t.isNotEmpty)
        .toList();
  }

  static bool _containsChineseChars(String text) {
    return RegExp(r'[\u4e00-\u9fff]').hasMatch(text);
  }

  static bool _isLangCodeHit(String normalizedLang, List<String> codes) {
    if (normalizedLang.isEmpty) return false;
    return _hasAnyBoundedToken(normalizedLang, codes);
  }

  static bool _isSimplifiedHit({
    required String normLang,
    required String normText,
  }) {
    return _isLangCodeHit(normLang, _simplifiedLangCodes) ||
        _hasAnyWord(normText, _simplifiedChineseWords) ||
        _hasAnyBoundedToken(normText, _simplifiedAsciiTokens);
  }

  static bool _isTraditionalHit({
    required String normLang,
    required String normText,
  }) {
    return _isLangCodeHit(normLang, _traditionalLangCodes) ||
        _hasAnyWord(normText, _traditionalChineseWords) ||
        _hasAnyBoundedToken(normText, _traditionalAsciiTokens);
  }

  static bool _isGenericChineseHit({
    required String normLang,
    required String normText,
  }) {
    return _isLangCodeHit(normLang, _chineseLangCodes) ||
        _hasAnyWord(normText, _genericChineseWords) ||
        _hasAnyBoundedToken(normText, _genericChineseAsciiTokens);
  }

  static bool _isBilingualChineseHit(String normText) {
    return _hasAnyWord(normText, _bilingualChineseWords) ||
        _hasAnyBoundedToken(normText, _bilingualAsciiTokens);
  }

  static bool _isForeignHit({
    required String normLang,
    required String normText,
  }) {
    return _isLangCodeHit(normLang, _foreignLangTokens) ||
        _hasAnyBoundedToken(normText, _foreignLangTokens) ||
        _hasAnyWord(normText, _foreignChineseWords);
  }

  static bool _isForced({
    required String normText,
    bool flag = false,
  }) {
    return flag ||
        _hasAnyBoundedToken(normText, _forcedAsciiTokens) ||
        _hasAnyWord(normText, _forcedWords);
  }

  static bool _isCommentary(String normText) {
    return _hasAnyBoundedToken(normText, _commentaryAsciiTokens) ||
        _hasAnyWord(normText, _commentaryWords);
  }

  static bool _isHearingImpaired({
    required String normText,
    bool flag = false,
  }) {
    return flag ||
        _hasAnyBoundedToken(normText, _sdhAsciiTokens) ||
        _hasAnyWord(normText, _sdhWords);
  }

  static int _formatScore({required String codec, required String fileName}) {
    final c = _normalize(codec);
    final ext = fileExtension(fileName);
    if (c == 'ass' ||
        c == 'ssa' ||
        ext == '.ass' ||
        ext == '.ssa') {
      return 12;
    }
    if (c == 'srt' ||
        c == 'subrip' ||
        c == 'webvtt' ||
        c == 'vtt' ||
        c == 'text' ||
        ext == '.srt' ||
        ext == '.vtt') {
      return 10;
    }
    if (c.contains('pgs') ||
        c.contains('vobsub') ||
        c.contains('dvd_subtitle') ||
        c.contains('hdmv') ||
        ext == '.sup' ||
        ext == '.idx' ||
        ext == '.sub') {
      return -15;
    }
    return 0;
  }

  static int _penaltyScore({
    required String normText,
    bool isForcedFlag = false,
    bool isSdhFlag = false,
  }) {
    var penalty = 0;
    if (_isForced(normText: normText, flag: isForcedFlag)) {
      penalty -= 500;
    }
    if (_isCommentary(normText)) {
      penalty -= 500;
    }
    if (_isHearingImpaired(normText: normText, flag: isSdhFlag)) {
      penalty -= 400;
    }
    return penalty;
  }

  static String _externalSuffix(String videoFileName, String subFileName) {
    final vStem = fileStem(videoFileName);
    final sStem = fileStem(subFileName);
    if (vStem.isNotEmpty &&
        sStem.toLowerCase().startsWith(vStem.toLowerCase())) {
      return sStem.substring(vStem.length);
    }
    return sStem;
  }

  /// 计算单个候选（外挂或内封）在指定偏好语言下的评分。
  /// 返回 `null` 表示该候选不匹配目标语言，不进入目标语言候选池。
  static int? _scoreChineseCandidate({
    required String lang,
    required String text,
    required String codec,
    required String fileName,
    required bool isExternal,
    required bool allowBareExternalFallback,
    bool isForcedFlag = false,
    bool isSdhFlag = false,
  }) {
    final normLang = _normalize(lang);
    final normText = _normalize(text);

    final isSimp = _isSimplifiedHit(normLang: normLang, normText: normText);
    final isTrad = _isTraditionalHit(normLang: normLang, normText: normText);
    final isGeneric =
        _isGenericChineseHit(normLang: normLang, normText: normText);

    int base;
    if (isSimp) {
      base = 300;
    } else if (isTrad) {
      base = 200;
    } else if (isGeneric) {
      base = 100;
    } else if (allowBareExternalFallback &&
        !_isForeignHit(normLang: normLang, normText: normText)) {
      base = 50;
    } else {
      return null;
    }

    var score = base;
    if (_isBilingualChineseHit(normText)) {
      score += 40;
    }
    if (normText.contains('特效')) {
      score += 5;
    }
    if (isExternal) {
      score += 15;
    }
    score += _formatScore(codec: codec, fileName: fileName);
    score += _penaltyScore(
      normText: normText,
      isForcedFlag: isForcedFlag,
      isSdhFlag: isSdhFlag,
    );
    return score;
  }

  static int? _scorePreferredNonChineseCandidate({
    required String preferredLang,
    required String lang,
    required String text,
    required String codec,
    required String fileName,
    required bool isExternal,
    bool isForcedFlag = false,
    bool isSdhFlag = false,
  }) {
    final normLang = _normalize(lang);
    final normText = _normalize(text);
    final isEn = preferredLang == 'en';
    final langCodes = isEn ? _englishLangCodes : _japaneseLangCodes;
    final asciiTokens = isEn ? _englishAsciiTokens : _japaneseAsciiTokens;
    final words = isEn ? _englishWords : _japaneseWords;

    final langHit = _isLangCodeHit(normLang, langCodes);
    final textHit =
        _hasAnyWord(normText, words) || _hasAnyBoundedToken(normText, asciiTokens);
    if (!langHit && !textHit) return null;

    var score = 200;
    if (langHit) score += 20;
    if (isExternal) score += 15;
    score += _formatScore(codec: codec, fileName: fileName);
    score += _penaltyScore(
      normText: normText,
      isForcedFlag: isForcedFlag,
      isSdhFlag: isSdhFlag,
    );
    return score;
  }

  static bool isChineseText(String text, {bool allowBareMatch = false}) {
    final norm = _normalize(text);
    if (_isSimplifiedHit(normLang: '', normText: norm) ||
        _isTraditionalHit(normLang: '', normText: norm) ||
        _isGenericChineseHit(normLang: '', normText: norm)) {
      return true;
    }
    if (allowBareMatch && !_isForeignHit(normLang: '', normText: norm)) {
      return true;
    }
    return false;
  }

  static bool isChineseTrack(MediaTrackInfo track) {
    final text = '${track.title} ${track.externalFilename}';
    return _scoreChineseCandidate(
          lang: track.language,
          text: text,
          codec: track.codec,
          fileName: track.externalFilename.isNotEmpty
              ? track.externalFilename
              : track.title,
          isExternal: track.isExternal,
          allowBareExternalFallback: false,
          isForcedFlag: track.isForced,
          isSdhFlag: track.isHearingImpaired,
        ) !=
        null;
  }

  static bool isSimplifiedTrack(MediaTrackInfo track) {
    final normLang = _normalize(track.language);
    final normText = _normalize('${track.title} ${track.externalFilename}');
    return _isSimplifiedHit(normLang: normLang, normText: normText);
  }

  static bool isTraditionalTrack(MediaTrackInfo track) {
    final normLang = _normalize(track.language);
    final normText = _normalize('${track.title} ${track.externalFilename}');
    return _isTraditionalHit(normLang: normLang, normText: normText);
  }

  static bool isEnglishTrack(MediaTrackInfo track) {
    return _scorePreferredNonChineseCandidate(
          preferredLang: 'en',
          lang: track.language,
          text: '${track.title} ${track.externalFilename}',
          codec: track.codec,
          fileName: track.externalFilename.isNotEmpty
              ? track.externalFilename
              : track.title,
          isExternal: track.isExternal,
          isForcedFlag: track.isForced,
          isSdhFlag: track.isHearingImpaired,
        ) !=
        null;
  }

  static bool isJapaneseTrack(MediaTrackInfo track) {
    return _scorePreferredNonChineseCandidate(
          preferredLang: 'ja',
          lang: track.language,
          text: '${track.title} ${track.externalFilename}',
          codec: track.codec,
          fileName: track.externalFilename.isNotEmpty
              ? track.externalFilename
              : track.title,
          isExternal: track.isExternal,
          isForcedFlag: track.isForced,
          isSdhFlag: track.isHearingImpaired,
        ) !=
        null;
  }

  /// 对单条轨道进行评分（便于诊断或单测断言分值）。
  static int? scoreTrack(
    MediaTrackInfo track, {
    String preferredLang = 'zh',
  }) {
    final text = '${track.title} ${track.externalFilename}';
    final fileName = track.externalFilename.isNotEmpty
        ? track.externalFilename
        : track.title;
    if (preferredLang == 'en' || preferredLang == 'ja') {
      return _scorePreferredNonChineseCandidate(
        preferredLang: preferredLang,
        lang: track.language,
        text: text,
        codec: track.codec,
        fileName: fileName,
        isExternal: track.isExternal,
        isForcedFlag: track.isForced,
        isSdhFlag: track.isHearingImpaired,
      );
    }
    return _scoreChineseCandidate(
      lang: track.language,
      text: text,
      codec: track.codec,
      fileName: fileName,
      isExternal: track.isExternal,
      allowBareExternalFallback: false,
      isForcedFlag: track.isForced,
      isSdhFlag: track.isHearingImpaired,
    );
  }

  /// 将字幕偏好语言代码映射为 `libmpv` `slang` 属性值。
  static String slangForPreference(String preferredLang) {
    return switch (preferredLang) {
      'en' => 'en,eng,en-US,en-GB',
      'ja' => 'ja,jpn,jp,ja-JP',
      'auto' => '',
      'off' => '',
      _ => 'zh-Hans,zh-CN,zh,chi,zho,chs,zh-Hant,zh-TW,cht,cmn',
    };
  }

  /// 从轨道或外挂字幕名中提取关键词（如 `简`、`繁`、`CHS`、`CHT`、`ASS`、`SRT`）。
  static List<String> extractKeywords(String text) {
    final norm = _normalize(text);
    final tokens = _tokenize(text);
    const candidates = [
      'chs',
      'cht',
      'sc',
      'tc',
      'cn',
      'gb',
      'big5',
      'zh-cn',
      'zh-sg',
      'zh-hans',
      'zh-tw',
      'zh-hk',
      'zh-hant',
      'zh',
      'chi',
      'zho',
      'cmn',
      'yue',
      'eng',
      'jpn',
      'ass',
      'ssa',
      'srt',
      'pgs',
      'sup',
      'vtt',
      '简体',
      '简中',
      '简英',
      '简双',
      '简日',
      '繁体',
      '繁中',
      '繁英',
      '正体',
      '中英',
      '中字',
      '中文',
      '双语',
      '特效',
      '官译',
      '国配',
      '粤语',
    ];
    final found = <String>{};
    for (final c in candidates) {
      if (_containsChineseChars(c)) {
        if (norm.contains(c)) found.add(c);
      } else if (tokens.contains(c) || _hasBoundedToken(norm, c)) {
        found.add(c);
      }
    }
    return found.toList();
  }

  static SeriesSubtitlePref buildPrefForNone() {
    return SeriesSubtitlePref(
      sourceType: 'none',
      updatedAtEpochMs: DateTime.now().millisecondsSinceEpoch,
    );
  }

  static SeriesSubtitlePref buildPrefForEmbedded({
    required MediaTrackInfo track,
    required List<MediaTrackInfo> realTracks,
  }) {
    final idx = realTracks.indexWhere((t) => t.id == track.id);
    final raw = '${track.title} ${track.language} ${track.codec}';
    return SeriesSubtitlePref(
      sourceType: 'embedded',
      language: track.language.isEmpty ? null : track.language,
      title: track.title.isEmpty ? null : track.title,
      keywords: extractKeywords(raw),
      trackIndex: idx >= 0 ? idx : null,
      updatedAtEpochMs: DateTime.now().millisecondsSinceEpoch,
    );
  }

  static SeriesSubtitlePref buildPrefForExternal({
    required String videoFileName,
    required String subtitleFileName,
  }) {
    final suffix = _externalSuffix(videoFileName, subtitleFileName);
    final keywords = extractKeywords('$suffix $subtitleFileName');
    return SeriesSubtitlePref(
      sourceType: 'external',
      title: subtitleFileName,
      keywords: keywords,
      externalExt: fileExtension(subtitleFileName),
      updatedAtEpochMs: DateTime.now().millisecondsSinceEpoch,
    );
  }

  /// 起播 / 轨道就绪自动选轨：
  /// 1) 若存在同目录历史记忆，优先按来源/关键词/语言/轨道索引匹配；
  /// 2) 否则将同目录同名外挂字幕 + 内封字幕轨统一纳入评分模型排序：
  ///    - `zh`（默认）：简体 > 繁体 > 泛中文，双语/特效适当加分，同级外挂略优、文本略优于图形，强惩罚 forced/commentary/sdh；
  ///    - `en` / `ja`：走同一套 `lang + title` 联合识别与评分；
  ///    - `auto`：优先内嵌首轨（跟随片源默认）> 同目录同名外挂 > 关闭；
  ///    - `off`：默认关闭字幕。
  static SubtitlePickResult pickAutoSubtitle({
    required String videoFileName,
    required List<MediaTrackInfo> embeddedTracks,
    required List<OpenListEntry> siblingSubtitles,
    SeriesSubtitlePref? seriesPref,
    String preferredLang = 'zh',
  }) {
    final realEmbedded = embeddedTracks
        .where((t) => t.id != 'no' && t.id != 'auto')
        .toList();
    final sameNameSubs = siblingSubtitles
        .where(
          (s) => isSameNameSubtitle(
            videoFileName: videoFileName,
            subtitleFileName: s.name,
          ),
        )
        .toList();

    if (seriesPref != null) {
      if (seriesPref.sourceType == 'none') {
        return const SubtitlePickResult.none();
      }
      if (seriesPref.sourceType == 'external') {
        final extMatch = _matchExternalByPref(
          videoFileName: videoFileName,
          candidates: sameNameSubs.isNotEmpty ? sameNameSubs : siblingSubtitles,
          pref: seriesPref,
        );
        if (extMatch != null) {
          return SubtitlePickResult.external(extMatch);
        }
      }
      if (seriesPref.sourceType == 'embedded' && realEmbedded.isNotEmpty) {
        final embMatch = _matchEmbeddedByPref(
          tracks: realEmbedded,
          pref: seriesPref,
        );
        if (embMatch != null) {
          return SubtitlePickResult.embedded(embMatch.id);
        }
      }
    }

    if (preferredLang == 'off') {
      return const SubtitlePickResult.none();
    }

    if (preferredLang == 'auto') {
      if (realEmbedded.isNotEmpty) {
        return SubtitlePickResult.embedded(realEmbedded.first.id);
      }
      if (sameNameSubs.isNotEmpty) {
        return SubtitlePickResult.external(sameNameSubs.first);
      }
      return const SubtitlePickResult.none();
    }

    final candidates = <_ScoredSubtitleCandidate>[];
    var order = 0;

    if (preferredLang == 'en' || preferredLang == 'ja') {
      for (final sub in sameNameSubs) {
        final suffix = _externalSuffix(videoFileName, sub.name);
        final score = _scorePreferredNonChineseCandidate(
          preferredLang: preferredLang,
          lang: '',
          text: '$suffix ${sub.name}',
          codec: '',
          fileName: sub.name,
          isExternal: true,
        );
        if (score != null) {
          candidates.add(
            _ScoredSubtitleCandidate(
              result: SubtitlePickResult.external(sub),
              score: score,
              order: order++,
            ),
          );
        }
      }
      for (final track in realEmbedded) {
        final score = _scorePreferredNonChineseCandidate(
          preferredLang: preferredLang,
          lang: track.language,
          text: '${track.title} ${track.externalFilename}',
          codec: track.codec,
          fileName: track.externalFilename.isNotEmpty
              ? track.externalFilename
              : track.title,
          isExternal: track.isExternal,
          isForcedFlag: track.isForced,
          isSdhFlag: track.isHearingImpaired,
        );
        if (score != null) {
          candidates.add(
            _ScoredSubtitleCandidate(
              result: SubtitlePickResult.embedded(track.id),
              score: score,
              order: order++,
            ),
          );
        }
      }
    } else {
      // 默认 `zh`：外挂与内封统一评分
      for (final sub in sameNameSubs) {
        final suffix = _externalSuffix(videoFileName, sub.name);
        final score = _scoreChineseCandidate(
          lang: '',
          text: suffix,
          codec: '',
          fileName: sub.name,
          isExternal: true,
          allowBareExternalFallback: suffix.trim().isEmpty,
        );
        if (score != null) {
          candidates.add(
            _ScoredSubtitleCandidate(
              result: SubtitlePickResult.external(sub),
              score: score,
              order: order++,
            ),
          );
        }
      }
      for (final track in realEmbedded) {
        final score = _scoreChineseCandidate(
          lang: track.language,
          text: '${track.title} ${track.externalFilename}',
          codec: track.codec,
          fileName: track.externalFilename.isNotEmpty
              ? track.externalFilename
              : track.title,
          isExternal: track.isExternal,
          allowBareExternalFallback: false,
          isForcedFlag: track.isForced,
          isSdhFlag: track.isHearingImpaired,
        );
        if (score != null) {
          candidates.add(
            _ScoredSubtitleCandidate(
              result: SubtitlePickResult.embedded(track.id),
              score: score,
              order: order++,
            ),
          );
        }
      }
    }

    if (candidates.isNotEmpty) {
      candidates.sort((a, b) {
        final cmp = b.score.compareTo(a.score);
        return cmp != 0 ? cmp : a.order.compareTo(b.order);
      });
      return candidates.first.result;
    }

    // 兜底：无目标语言候选时若存在同目录同名外挂字幕则选用
    if (sameNameSubs.isNotEmpty) {
      return SubtitlePickResult.external(sameNameSubs.first);
    }

    return const SubtitlePickResult.none();
  }

  static OpenListEntry? _matchExternalByPref({
    required String videoFileName,
    required List<OpenListEntry> candidates,
    required SeriesSubtitlePref pref,
  }) {
    final sameName = candidates
        .where(
          (s) => isSameNameSubtitle(
            videoFileName: videoFileName,
            subtitleFileName: s.name,
          ),
        )
        .toList();
    if (sameName.isEmpty) return null;

    OpenListEntry? best;
    var bestScore = -1;
    for (final sub in sameName) {
      var score = 0;
      final subKw = extractKeywords(sub.name);
      final normName = _normalize(sub.name);
      for (final kw in pref.keywords) {
        final normKw = _normalize(kw);
        if (subKw.contains(normKw) ||
            (_containsChineseChars(normKw)
                ? normName.contains(normKw)
                : _hasBoundedToken(normName, normKw))) {
          score += 3;
        }
      }
      if (pref.externalExt != null &&
          fileExtension(sub.name) == pref.externalExt) {
        score += 2;
      }
      if (score > bestScore) {
        bestScore = score;
        best = sub;
      }
    }
    return best;
  }

  static MediaTrackInfo? _matchEmbeddedByPref({
    required List<MediaTrackInfo> tracks,
    required SeriesSubtitlePref pref,
  }) {
    MediaTrackInfo? best;
    var bestScore = 0;
    for (var i = 0; i < tracks.length; i++) {
      final t = tracks[i];
      var score = 0;
      if (pref.title != null &&
          pref.title!.isNotEmpty &&
          t.title.toLowerCase() == pref.title!.toLowerCase()) {
        score += 6;
      }
      if (pref.language != null &&
          pref.language!.isNotEmpty &&
          _normalize(t.language) == _normalize(pref.language!)) {
        score += 4;
      }
      final normCombined = _normalize('${t.title} ${t.language} ${t.codec}');
      for (final kw in pref.keywords) {
        final normKw = _normalize(kw);
        if (_containsChineseChars(normKw)
            ? normCombined.contains(normKw)
            : _hasBoundedToken(normCombined, normKw)) {
          score += 2;
        }
      }
      if (pref.trackIndex != null && pref.trackIndex == i) {
        score += 1;
      }
      if (score > bestScore) {
        bestScore = score;
        best = t;
      }
    }
    if (best != null) return best;
    if (pref.trackIndex != null &&
        pref.trackIndex! >= 0 &&
        pref.trackIndex! < tracks.length) {
      return tracks[pref.trackIndex!];
    }
    return null;
  }
}
