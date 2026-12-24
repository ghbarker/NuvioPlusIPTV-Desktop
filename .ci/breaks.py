#!/usr/bin/env python3
"""Temporary: take each fix out, run its test, and check that the test fails."""
import re, subprocess, sys

C = 'composeApp/src/commonMain/kotlin/com/nuvio/app/features/livetv/'
D = 'composeApp/src/desktopMain/kotlin/com/nuvio/app/'
F = 'composeApp/src/fullCommonMain/kotlin/com/nuvio/app/features/trailer/'
P = C + 'parental/ParentalControls.kt'
R = C + 'record/LiveTvRecorder.kt'
S = C + 'record/LiveTvRecordingScheduler.kt'
UI = C + 'ui/'

def b(round, tests, path, old, new):
    return (round, tests.split(), path, old, new)

BREAKS = [
    # Lock
    b(1, 'aRenamedAdultGroupStaysLocked', P, '(!id.startsWith("vod:") && !id.startsWith(ChannelGroup.CUSTOM_PREFIX) && isAdult(id.substringAfter("::")))', 'false'),
    b(1, 'recordingsOfALockedGroupAreLeftOut', C + 'record/LockedRecordings.kt', 'if (unlocked ||', 'if (true ||'),
    b(1, 'theGroupIsSavedWithTheRecording', C + 'record/RecordingModels.kt', 'groupId?.let { put("groupId", it) }', ''),
    b(1, 'lockingAGroupAgainTakesBackWhatThePinOpened', C + 'data/LiveTvPreferences.kt', 'if (locked) ParentalControls.relock(groupId)', ''),
    b(1, 'aNewProfileOrPinLocksAgain', P, '.drop(1).collect { relock() }', '.drop(1).collect { }'),
    b(1, 'aCopyInALockedGroupNeedsThePin', P, 'return isLocked(spot,', 'return false && isLocked(spot,'),
    b(1, 'aReminderForALockedChannelAsksFirst', UI + 'PinGate.kt', 'if (locked) pending = channel to play else play()', 'play()'),
    b(1, 'comingBackFromTheTrayLocksWhatThePinOpened', D + 'features/menubar/DesktopMenuBarMode.kt', 'if (!windowOpen.value) com.nuvio', 'if (false) com.nuvio'),
    # Sign-out
    b(1, 'signingOutOfTheFirstSlotKeepsTheLiveTvSetupRecordingsAndDownloads', D + 'core/storage/DesktopAccounts.kt', '!(root == data(id) && (', '!(root == data(id) && false && ('),
    b(1, 'signOutDetachesAnAddedAccountsMediaWithoutExposingItToTheNextAccount', D + 'core/storage/DesktopAccounts.kt', '            detachDownloads(id)\n', ''),
    # Recording
    b(1, 'aCutOffRecordingIsHandedOutOnce', R, '.also { RecordingResumeNotes.remove(id) }', ''),
    b(1, 'aCatchupSaveCutOffIsSetAgain', S, '                saveAgain(cut, now)\n', ''),
    b(1, 'whatTheAppStopsAsItClosesIsKeptForNextTime', R, '        closing = true\n', ''),
    b(1, 'aChannelThatDoesntAnswerAtFirstIsTriedAgain', R, 'if (finite || refresh != null ||', 'if (true || finite || refresh != null ||'),
    b(1, 'theShowBeingRecordedIsntStartedAgain', S, 'running != null && running.programStartMs == program.startMs', 'false'),
    b(1, 'theNextShowIsSetWhileTheLastOneStillRecords', S, '&& running == null) {', ') {'),
    b(1, 'keepingTheNewestCountsShowsNotFiles', S, '.values.drop(keep).flatten()', '.values.flatten().drop(keep)'),
    b(1, 'anEpisodeThatMovedLeavesItsOldTime', S, '            _schedules.value = _schedules.value - moved.toSet()\n', ''),
    # Group list and episodes
    b(1, 'aFailedGroupListStopsTheUpdate', C + 'data/XtreamClient.kt', 'if (!categoriesOptional) throw XtreamCategoriesError(e)', ''),
    b(1, 'repeatsAreDroppedAndTheRestPutInOrder', C + 'ondemand/OnDemandRepository.kt', 'distinctBy { Triple(it.id, it.season, it.episode) }.', ''),
    # Guide group menu
    b(1, 'theGroupMenuAndThePinPrompt', UI + 'WindowsGuideNavigation.kt', 'GroupActionsSheet(group, section.channels, manage = GroupManageActions(', 'GroupActionsSheet(group, section.channels, manage = if (true) null else GroupManageActions('),
    # Audit items
    b(1, 'anotherSeasonsListDoesntStandInForTheOneAsked', C + 'ondemand/OnDemandRepository.kt', 'val only = episodes.map { it.season }.distinct().singleOrNull() ?: return false', 'val only = episodes.map { it.season }.distinct().singleOrNull() ?: return false\n        if (only > 0) return true'),
    b(1, 'aSeriesWhoseDetailsCantBeReadStopsSpinning', UI + 'OnDemandTitleSheet.kt', 'loaded == null -> Box', 'info == null -> Box'),
    b(1, 'aHomeFeedThatPausesCanBeAskedForMore', D + 'tv/MediaCatalog.kt', 'if (pause) end = false', ''),
    b(1, 'newProfilesUseTvCaptionAndUpcomingDefaultsWithoutOverwritingChoices', D + 'tv/NuTubeSettings.kt', 'read("captions_on", false)', 'read("captions_on", true)'),
    b(1, 'aLongPlaylistIsReadToTheEnd', D + 'tv/music/YtMusicRepository.kt', 'if (first.type == BrowseType.ARTIST) return first', 'if (first.type != BrowseType.ARTIST) return first'),
    b(1, 'deletingOneRecordingAsksFirst', UI + 'RecordingsScreen.kt', 'onClick = { confirmDelete = true })', 'onClick = { LiveTvRecorder.delete(rec.id); onDismiss() })'),
    b(1, 'hiddenScoresCoverTheStatusAndTheReplayName', UI + 'sports/SportsUi.kt', 'if (hideScores && statusTellsScore(this)) null', 'if (false) null'),
    b(1, 'aCopyOfAnUnassignedChannelCanBeAutomatic', C + 'model/LiveTvModels.kt', 'Automatic.takeIf { ChannelPlacement', 'Automatic.takeIf { false && ChannelPlacement'),
    b(1, 'anEmptiedNameKeepsTheOldOne', UI + 'LiveTvSettingsPage.kt', 'typed.ifBlank { previous.ifBlank { fallback } }', 'typed.ifBlank { fallback }'),
    b(1, 'aReplacedSearchStopsInsteadOfAnswering', UI + 'FixMatchSheet.kt', '    currentCoroutineContext().ensureActive()\n', ''),
    b(1, 'aRecordingsErrorTextHidesTheSignIn', R, 'val problem = problem?.let { redactReportText(it) }', 'val problem = problem'),
    b(1, 'aScoreReadsInTheScoreboardsOrder', UI + 'sports/SportsGameScreen.kt', 'if (homeFirst) "$home', 'if (false) "$home'),
    b(1, 'thePickedRecordingChannelStaysWhenTheMatchesMove', UI + 'sports/SportsGameScreen.kt', 'val chosen = channels.firstOrNull { it.channel.key == pick?.channel?.key } ?: channels.firstOrNull()', 'val chosen = channels.getOrNull(if (pick == null) 0 else 1)'),
    b(1, 'aShowPlaysTheFirstUnwatchedEpisodeAndCanBeMarkedWatched', UI + 'RecordingShows.kt', 'episodes.firstOrNull { !watched(it) } ?: episodes.first()', 'episodes.first()'),
    b(1, 'checkingStreamsIsShownWhileItRuns', C + 'sports/SportsAutoplay.kt', '_checking.value = true', '_checking.value = false'),
    b(1, 'aTableThatDidntLoadSaysSo', UI + 'sports/SportsLeagueScreen.kt', 'stringResource(Res.string.livetv_sports_table_failed)', '"No table"'),
    b(1, 'aNumberThatIsntAYearKeepsTitlesApart', C + 'ondemand/VodContinueTwins.kt', '> VodTitles.latestYear()) m.value else ""', '> 9999) m.value else ""'),
    b(1, 'historyShowsWhatTheFeedFiltersHide', D + 'tv/MediaCatalog.kt', '(history || !shortsHidden || !tile.isShort)', '(!shortsHidden || !tile.isShort)'),
    b(1, 'anUprightVideosQualityIsItsShortSide', F + 'InAppYouTubeExtractor.kt', 'width < height) width else height', 'width < 0) width else height'),
    b(1, 'gainIsBoundedAndReversible', D + 'features/player/desktop/DesktopPlayerVolume.kt', '/ 60.0)', '/ 20.0)'),
    # Second and third rounds: a second part of a test already broken above.
    b(2, 'theGroupMenuAndThePinPrompt', UI + 'WindowsGuideNavigation.kt', '.takeIf { lockable && !lockSet }', '.takeIf { false }'),
    b(2, 'aShowPlaysTheFirstUnwatchedEpisodeAndCanBeMarkedWatched', UI + 'RecordingShows.kt', 'if (show.episodes.any { spots[it.id]?.watched != true }) TextButton', 'if (false) TextButton'),
    b(2, 'hiddenScoresCoverTheStatusAndTheReplayName', C + 'sports/SportsMatchReasonText.kt', 'return if (hideScores && kind != null) videoKindText(kind) else m.channel.name', 'return m.channel.name'),
    b(3, 'theGroupMenuAndThePinPrompt', UI + 'LiveTvGuideScreen.kt', '(it.channels.isNotEmpty() || it.group.locked)', 'it.channels.isNotEmpty()'),
]

CLASSES = ['*ParentalLockDesktopTest', '*ParentalAuditFixesTest', '*DesktopTrayRelockTest', '*DesktopAccountsTest',
    '*RecordingResumeDesktopTest', '*RecordingAuditFixesTest', '*XtreamCategoriesDesktopTest', '*RepeatedEpisodeDesktopTest',
    '*GuideScreenDesktopTest', '*AuditFixesDesktopTest', '*AuditScreensDesktopTest', '*NuTubeAuditFixesTest',
    '*NuTubeCaptionsTest', '*DesktopOutputGainTest']

def apply(path, old, new):
    text = open(path, encoding='utf-8', newline='').read()
    crlf = '\r\n' in text
    text = text.replace('\r\n', '\n')
    assert text.count(old) == 1, (path, text.count(old), old)
    text = text.replace(old, new)
    open(path, 'w', encoding='utf-8', newline='').write(text.replace('\n', '\r\n') if crlf else text)

def restore():
    subprocess.run(['git', 'checkout', '-q', '--', 'composeApp/src/commonMain', 'composeApp/src/desktopMain', 'composeApp/src/fullCommonMain'], check=True)

sys.stdout.reconfigure(encoding='utf-8')
# Seen to fail in run 51629935486, so not run again.
SEEN = set(['aCatchupSaveCutOffIsSetAgain', 'aChannelThatDoesntAnswerAtFirstIsTriedAgain', 'aCopyInALockedGroupNeedsThePin', 'aCutOffRecordingIsHandedOutOnce', 'aFailedGroupListStopsTheUpdate', 'aHomeFeedThatPausesCanBeAskedForMore', 'aLongPlaylistIsReadToTheEnd', 'aNewProfileOrPinLocksAgain', 'aReminderForALockedChannelAsksFirst', 'aRenamedAdultGroupStaysLocked', 'anEpisodeThatMovedLeavesItsOldTime', 'anotherSeasonsListDoesntStandInForTheOneAsked', 'comingBackFromTheTrayLocksWhatThePinOpened', 'keepingTheNewestCountsShowsNotFiles', 'lockingAGroupAgainTakesBackWhatThePinOpened', 'newProfilesUseTvCaptionAndUpcomingDefaultsWithoutOverwritingChoices', 'recordingsOfALockedGroupAreLeftOut', 'repeatsAreDroppedAndTheRestPutInOrder', 'signOutDetachesAnAddedAccountsMediaWithoutExposingItToTheNextAccount', 'signingOutOfTheFirstSlotKeepsTheLiveTvSetupRecordingsAndDownloads', 'theGroupIsSavedWithTheRecording', 'theGroupMenuAndThePinPrompt', 'theNextShowIsSetWhileTheLastOneStillRecords', 'theShowBeingRecordedIsntStartedAgain', 'whatTheAppStopsAsItClosesIsKeptForNextTime'])
BREAKS = [x for x in BREAKS if x[0] > 1]
bad = 0
for number in (2, 3):
    chosen = [x for x in BREAKS if x[0] == number]
    for _, _, path, old, new in chosen:
        apply(path, old, new)
    if '--check' in sys.argv:
        restore()
        print(f'round {number}: {len(chosen)} reversals apply')
        continue
    filters = []
    for name in CLASSES:
        filters += ['--tests', name]
    run = subprocess.run(sys.argv[1:] + filters, capture_output=True, text=True, encoding='utf-8', errors='replace')
    restore()
    lines = (run.stdout + run.stderr).splitlines()
    if not any(l.startswith('TOTAL ') for l in lines):
        print('\n'.join(lines[-80:]))
        sys.exit(f'round {number}: the tests did not run (exit {run.returncode})')
    if any(l.startswith('e: ') for l in lines):
        print('\n'.join(l for l in lines if l.startswith('e: ')))
        sys.exit(f'round {number} did not compile')
    failed = [i for i, l in enumerate(lines) if l.rstrip().endswith('FAILED') and ' > ' in l]
    for _, tests, path, old, _ in chosen:
        for test in tests:
            hit = next((i for i in failed if test.lower() in lines[i].lower()), None)
            why = lines[hit + 1].strip()[:220] if hit is not None else ''
            bad += hit is None
            print(f'round {number} {"FAILED-AS-EXPECTED" if hit is not None else "DID-NOT-FAIL"} {test} :: {why}', flush=True)
    for i in failed:
        print(f'round {number} failed line: {lines[i]}')
if bad:
    sys.exit(f'{bad} tests did not fail without their fix')
