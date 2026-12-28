import 'package:flutter_test/flutter_test.dart';
import 'package:rw_player/core/network/openlist_api.dart';
import 'package:rw_player/player/player_backend.dart';
import 'package:rw_player/player/subtitle_matcher.dart';

OpenListEntry _subEntry(String name) => OpenListEntry(
      name: name,
      size: 1024,
      isDir: false,
      modified: '',
      type: 0,
    );

void main() {
  group('SubtitleMatcher 欧美剧中文识别与评分', () {
    test('lang="und", title="简英双语" vs lang="eng", default=true 必选简英双语', () {
      const tracks = [
        MediaTrackInfo(
          id: '1',
          title: 'English',
          language: 'eng',
          codec: 'subrip',
        ),
        MediaTrackInfo(
          id: '2',
          title: '简英双语',
          language: 'und',
          codec: 'ass',
        ),
      ];

      final res = SubtitleMatcher.pickAutoSubtitle(
        videoFileName: 'Breaking.Bad.S01E01.2160p.mkv',
        embeddedTracks: tracks,
        siblingSubtitles: const [],
        preferredLang: 'zh',
      );
      expect(res.embeddedTrackId, '2');
      expect(res.externalSubtitle, isNull);
      expect(res.disableSubtitle, isFalse);
    });

    test('lang="zh-Hans", title="Forced" vs lang="zh-Hans", title="简体中文" 必选完整简体', () {
      const tracks = [
        MediaTrackInfo(
          id: '1',
          title: 'Forced',
          language: 'zh-Hans',
          codec: 'subrip',
        ),
        MediaTrackInfo(
          id: '2',
          title: '简体中文',
          language: 'zh-Hans',
          codec: 'subrip',
        ),
      ];

      final res = SubtitleMatcher.pickAutoSubtitle(
        videoFileName: 'Breaking.Bad.S01E02.mkv',
        embeddedTracks: tracks,
        siblingSubtitles: const [],
        preferredLang: 'zh',
      );
      expect(res.embeddedTrackId, '2');
    });

    test('lang="chi", title="繁体" vs lang="und", title="CHS&ENG" 优先简体双语', () {
      const tracks = [
        MediaTrackInfo(
          id: '1',
          title: '繁体',
          language: 'chi',
          codec: 'ass',
        ),
        MediaTrackInfo(
          id: '2',
          title: 'CHS&ENG',
          language: 'und',
          codec: 'ass',
        ),
      ];

      final res = SubtitleMatcher.pickAutoSubtitle(
        videoFileName: 'Breaking.Bad.S01E03.mkv',
        embeddedTracks: tracks,
        siblingSubtitles: const [],
        preferredLang: 'zh',
      );
      expect(res.embeddedTrackId, '2');
    });

    test('标题含 Description / Disc 1 / French 不会被 sc/tc/cn 误判为中文', () {
      const descTrack = MediaTrackInfo(
        id: '1',
        title: 'Description',
        language: 'und',
        codec: 'subrip',
      );
      const discTrack = MediaTrackInfo(
        id: '2',
        title: 'Disc 1 Audio Commentary',
        language: 'und',
        codec: 'subrip',
      );
      const frenchTrack = MediaTrackInfo(
        id: '3',
        title: 'French',
        language: 'fre',
        codec: 'subrip',
      );
      const switchTrack = MediaTrackInfo(
        id: '4',
        title: 'Watch Notes',
        language: 'und',
        codec: 'subrip',
      );
      const engLabelTrack = MediaTrackInfo(
        id: '5',
        title: '英文',
        language: 'und',
        codec: 'subrip',
      );

      expect(SubtitleMatcher.isChineseText('Description'), isFalse);
      expect(SubtitleMatcher.isChineseText('Disc 1'), isFalse);
      expect(SubtitleMatcher.isChineseText('French'), isFalse);
      expect(SubtitleMatcher.isChineseText('Watch Notes'), isFalse);
      expect(SubtitleMatcher.isSimplifiedTrack(descTrack), isFalse);
      expect(SubtitleMatcher.isSimplifiedTrack(discTrack), isFalse);
      expect(SubtitleMatcher.isSimplifiedTrack(frenchTrack), isFalse);
      expect(SubtitleMatcher.isTraditionalTrack(switchTrack), isFalse);
      expect(SubtitleMatcher.isSimplifiedTrack(engLabelTrack), isFalse);

      final res = SubtitleMatcher.pickAutoSubtitle(
        videoFileName: 'Breaking.Bad.S01E04.mkv',
        embeddedTracks: const [descTrack, discTrack, frenchTrack, switchTrack],
        siblingSubtitles: const [],
        preferredLang: 'zh',
      );
      expect(res.disableSubtitle, isTrue);
    });

    test('slangForPreference(zh) 完整包含要求顺序', () {
      expect(
        SubtitleMatcher.slangForPreference('zh'),
        'zh-Hans,zh-CN,zh,chi,zho,chs,zh-Hant,zh-TW,cht,cmn',
      );
    });

    test('强惩罚 commentary / 解说 / SDH / hearing impaired', () {
      const tracks = [
        MediaTrackInfo(
          id: '1',
          title: '简体中文 SDH',
          language: 'zh-Hans',
          codec: 'ass',
        ),
        MediaTrackInfo(
          id: '2',
          title: '简体中文 导演解说',
          language: 'zh-Hans',
          codec: 'ass',
        ),
        MediaTrackInfo(
          id: '3',
          title: '繁体中文',
          language: 'zh-Hant',
          codec: 'srt',
        ),
      ];

      final res = SubtitleMatcher.pickAutoSubtitle(
        videoFileName: 'Show.S01E01.mkv',
        embeddedTracks: tracks,
        siblingSubtitles: const [],
        preferredLang: 'zh',
      );
      expect(res.embeddedTrackId, '3');
    });

    test('同级下外挂字幕略优于内封，文本字幕略优于图形字幕', () {
      const embeddedPgs = MediaTrackInfo(
        id: '1',
        title: '简体中文',
        language: 'zh-Hans',
        codec: 'hdmv_pgs_subtitle',
      );
      const embeddedAss = MediaTrackInfo(
        id: '2',
        title: '简体中文',
        language: 'zh-Hans',
        codec: 'ass',
      );

      final pickEmb = SubtitleMatcher.pickAutoSubtitle(
        videoFileName: 'Movie.mkv',
        embeddedTracks: const [embeddedPgs, embeddedAss],
        siblingSubtitles: const [],
        preferredLang: 'zh',
      );
      expect(pickEmb.embeddedTrackId, '2');

      final pickExt = SubtitleMatcher.pickAutoSubtitle(
        videoFileName: 'Movie.mkv',
        embeddedTracks: const [embeddedAss],
        siblingSubtitles: [_subEntry('Movie.chs.ass')],
        preferredLang: 'zh',
      );
      expect(pickExt.externalSubtitle?.name, 'Movie.chs.ass');
    });

    test('外挂泛中文不压过内封完整简体中文', () {
      const embeddedSimp = MediaTrackInfo(
        id: '1',
        title: '简体中文',
        language: 'zh-Hans',
        codec: 'ass',
      );
      final res = SubtitleMatcher.pickAutoSubtitle(
        videoFileName: 'Movie.mkv',
        embeddedTracks: const [embeddedSimp],
        siblingSubtitles: [_subEntry('Movie.zh.srt')],
        preferredLang: 'zh',
      );
      expect(res.embeddedTrackId, '1');
    });

    test('扩展中文关键词与英文缩写（正体/官译/国配/粤语/yue/zh-sg/chs-eng/sc&en）', () {
      expect(SubtitleMatcher.isChineseText('zh-sg'), isTrue);
      expect(SubtitleMatcher.isChineseText('yue'), isTrue);
      expect(SubtitleMatcher.isChineseText('正体中文'), isTrue);
      expect(SubtitleMatcher.isChineseText('官译'), isTrue);
      expect(SubtitleMatcher.isChineseText('国配'), isTrue);
      expect(SubtitleMatcher.isChineseText('粤语'), isTrue);
      expect(SubtitleMatcher.isChineseText('chs-eng'), isTrue);
      expect(SubtitleMatcher.isChineseText('sc&en'), isTrue);
      expect(SubtitleMatcher.isChineseText('mandarin'), isTrue);
      expect(SubtitleMatcher.isChineseText('cantonese'), isTrue);
      expect(SubtitleMatcher.isChineseText('simplified'), isTrue);
      expect(SubtitleMatcher.isChineseText('traditional'), isTrue);
      expect(SubtitleMatcher.isChineseText('big5'), isTrue);
    });

    test('英文与日文优先模式同样走 lang+title 联合识别并避开 Forced/SDH', () {
      const enTracks = [
        MediaTrackInfo(
          id: '1',
          title: 'English Forced',
          language: 'eng',
          codec: 'subrip',
        ),
        MediaTrackInfo(
          id: '2',
          title: 'English SDH',
          language: 'eng',
          codec: 'subrip',
        ),
        MediaTrackInfo(
          id: '3',
          title: 'English',
          language: 'und',
          codec: 'subrip',
        ),
      ];
      final enRes = SubtitleMatcher.pickAutoSubtitle(
        videoFileName: 'Movie.mkv',
        embeddedTracks: enTracks,
        siblingSubtitles: const [],
        preferredLang: 'en',
      );
      expect(enRes.embeddedTrackId, '3');

      const jaTracks = [
        MediaTrackInfo(
          id: '1',
          title: 'Commentary',
          language: 'jpn',
          codec: 'ass',
        ),
        MediaTrackInfo(
          id: '2',
          title: '日本語',
          language: 'und',
          codec: 'ass',
        ),
      ];
      final jaRes = SubtitleMatcher.pickAutoSubtitle(
        videoFileName: 'Anime.mkv',
        embeddedTracks: jaTracks,
        siblingSubtitles: const [],
        preferredLang: 'ja',
      );
      expect(jaRes.embeddedTrackId, '2');
    });

    test('支持元数据 flag（isForced / isHearingImpaired）强惩罚与下划线语言码归一化', () {
      const tracks = [
        MediaTrackInfo(
          id: '1',
          title: 'Chinese',
          language: 'zh_hans',
          codec: 'ass',
          isForced: true,
        ),
        MediaTrackInfo(
          id: '2',
          title: 'Chinese',
          language: 'zh_cn',
          codec: 'srt',
          isHearingImpaired: true,
        ),
        MediaTrackInfo(
          id: '3',
          title: '繁中',
          language: 'zh_hant',
          codec: 'subrip',
        ),
      ];
      final res = SubtitleMatcher.pickAutoSubtitle(
        videoFileName: 'Breaking.Bad.S02E01.mkv',
        embeddedTracks: tracks,
        siblingSubtitles: const [],
        preferredLang: 'zh',
      );
      expect(res.embeddedTrackId, '3');
      expect(SubtitleMatcher.scoreTrack(tracks[0])!, lessThan(0));
      expect(SubtitleMatcher.scoreTrack(tracks[1])!, lessThan(0));
      expect(SubtitleMatcher.scoreTrack(tracks[2])!, greaterThan(200));

      const chsUnderscore = MediaTrackInfo(
        id: '4',
        title: 'CHS_ENG',
        language: 'und',
        codec: 'ass',
      );
      expect(SubtitleMatcher.isChineseTrack(chsUnderscore), isTrue);
      expect(SubtitleMatcher.isSimplifiedTrack(chsUnderscore), isTrue);
      expect(SubtitleMatcher.scoreTrack(chsUnderscore), 352);
    });
  });
}
