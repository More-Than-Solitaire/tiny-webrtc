# Audio and video: upstream's cases and ours

What became of each case of WebRTC's and web-platform-tests' tests of audio, video, tracks and how they're shown. `UpstreamMediaTests` has those that were
ported, and says at each what it's from; the licenses are in `loopback/licenses/`.

- **1121 cases, 189 of them ours**, 932 not. One is only ours if a test here would fail when what it's about breaks, and what's in brackets says where
  ours is less, or other.
- **Finds** are cases that failed when they were ported.
- To do this again for newer versions, list the cases there (`TEST_F`, `TEST_P`, `@Test`, `promise_test` and the like) and compare the names.

## WebRTC, `webrtc.googlesource.com/src` at a99b1de360ea

### `pc/peer_connection_integrationtest.cc`, 162 cases

| Case | Ours |
|---|---|
| EndToEndCallWithDtls | `UpstreamMediaTests.aCallGoesBothWays` |
| Send1280By720ResolutionAndReceive16To9AspectRatio | `UpstreamMediaTests.aCallGoesBothWays`<br>`UpstreamMediaTests.turnedPicturesArriveTurned` |
| OneWayMediaCall | `UpstreamMediaTests.mediaGoesOneWay` |
| EndToEndCallWithSendOnlyVideo | `UpstreamMediaTests.mediaGoesOneWay` |
| EndToEndCallWithReceiveOnlyVideo | `UpstreamMediaTests.mediaGoesOneWay` |
| EndToEndCallAddReceiveVideoToSendOnlyCall (twice there) | `UpstreamMediaTests.offersTurnMediaAround` |
| EndToEndCallAddReceiveVideoToSendOnlyCall (with a transceiver) | `UpstreamMediaTests.offersTurnMediaAround` |
| EndToEndCallAddSendVideoToReceiveOnlyCall | `UpstreamMediaTests.offersTurnMediaAround` |
| EndToEndCallRemoveReceiveVideoFromSendReceiveCall | `UpstreamMediaTests.offersTurnMediaAround` |
| EndToEndCallRemoveSendVideoFromSendReceiveCall | `UpstreamMediaTests.offersTurnMediaAround` |
| AudioToVideoUpgrade | `UpstreamMediaTests.mediaJoinsAConnectionWithChannelsOnly` |
| AddAudioToVideoOnlyCall | `UpstreamMediaTests.mediaJoinsAConnectionWithChannelsOnly` |
| BundlingEnabledWhileIceRestartOccurs | `UpstreamMediaTests.mediaFlowsThroughIceRestarts` |
| RotatedVideoWithoutCVOExtension (the pictures have the turned size) | `UpstreamMediaTests.turnedPicturesArriveTurned` |
| AnswererRejectsAudioSection | `UpstreamMediaTests.anAnswerTurnsDownMedia` |
| AnswererRejectsVideoSection | `UpstreamMediaTests.anAnswerTurnsDownMedia` |
| AnswererRejectsAudioAndVideoSections (with the channel its comment misses) | `UpstreamMediaTests.anAnswerTurnsDownMedia` |
| VideoRejectedInSubsequentOffer | `UpstreamMediaTests.mediaEndsAndComesBack` |
| EnableAudioAfterRejecting | `UpstreamMediaTests.mediaEndsAndComesBack` |
| EndToEndCallWithoutSsrcOrMsidSignaling | `UpstreamMediaTests.offersCanLeaveOutWhoseItIs` |
| EndToEndCallWithoutSsrcSignaling | `UpstreamMediaTests.offersCanLeaveOutWhoseItIs` |
| EndToEndCallWithTwoVideoTracks | `UpstreamMediaTests.twoVideosAreToldApart` |
| EndToEndCallWithTwoVideoTracksAndNoSignaledSsrc | `UpstreamMediaTests.twoVideosAreToldApart` |
| EndToEndCallWithTwoVideoTracksNoBundleNoSignaledSsrcAndNoMid | `UpstreamMediaTests.twoVideosAreToldApart` |
| NoStreamsMsidLinePresent | `UpstreamMediaTests.offersCanLeaveOutWhoseItIs` |
| NoStreamsMsidLineMissing | `UpstreamMediaTests.offersCanLeaveOutWhoseItIs` |
| EndToEndCallWithSpecCompliantMaxBundleOffer (what the script makes of a line with port 0 that is `bundle-only`) | page: "a line that ended is not in use" |
| GetStatsForUnsignaledStreamWithNewStatsApi (the level of the audio) | `UpstreamMediaTests.offersCanLeaveOutWhoseItIs` |
| GetMediaStatsForUnsignaledStreamWithNewStatsApi (the level of the audio) | `UpstreamMediaTests.offersCanLeaveOutWhoseItIs` |
| MediaContinuesFlowingAfterIceRestart | `UpstreamMediaTests.mediaFlowsThroughIceRestarts` |
| NoDisconnectionDuringIceRestart | `UpstreamMediaTests.mediaFlowsThroughIceRestarts` |
| AddMediaToConnectedBundleDoesNotRestartIce | `UpstreamMediaTests.mediaJoinsAConnectionWithChannelsOnly` |
| NewTracksDoNotCauseNewCandidates | `UpstreamMediaTests.mediaJoinsAConnectionWithChannelsOnly` |
| VideoFlowsAfterMediaSectionIsRejectedAndRecycled | `UpstreamMediaTests.mediaEndsAndComesBack` |
| ReOfferWithStoppedBundleTaggedTransceiver (**a find**) | `UpstreamMediaTests.theFirstLineCanEnd` |
| StopTransceiverEndsIncomingAudioTrack | `UpstreamMediaTests.mediaEndsAndComesBack` |
| StopTransceiverEndsIncomingVideoTrack | `UpstreamMediaTests.mediaEndsAndComesBack` |
| RemoveAndAddTrackWithNewStreamId | `GroupTests.followsWhoComesAndGoes`<br>page: "a line that goes to somebody else is a new track" |
| MediaFlowsWhenCandidatesSetOnlyInSdp | `UpstreamMediaTests.aCallGoesBothWays` |
| DISABLED_AudioKeepsFlowingAfterImplicitRollback (**a find**, in the video) | `UpstreamMediaTests.mediaFlowsWhenBothOfferAtOnce` |
| RenegotiateManyAudioTransceivers | `UpstreamMediaTests.linesCanComeLittleByLittle` |
| DISABLED_RenegotiateManyVideoTransceivers (up to 8) | `UpstreamMediaTests.linesCanComeLittleByLittle` |
| RenegotiateManyVideoTransceiversAndWatchAudioDelay (up to 8, and without the delay) | `UpstreamMediaTests.linesCanComeLittleByLittle` |
| OneAudioLocalToNoMediaRemote | `UpstreamMediaTests.turnsDownWhatTheAppDoesNotWant` |
| OneAudioOneVideoToNoMediaRemote | `UpstreamMediaTests.turnsDownWhatTheAppDoesNotWant`<br>`UpstreamMediaTests.anAnswerTurnsDownMedia` |
| OneAudioOneVideoLocalToOneAudioOneVideoRemote | `UpstreamMediaTests.aCallGoesBothWays` |
| ReverseRolesOneAudioLocalToOneVideoRemote | `UpstreamMediaTests.mediaGoesOneWay` |

- **The API has nothing like it** (48): RtpReceiverObserverOnFirstPacketReceived; RtpReceiverObserverOnSourceChanged; RtpReceiverObserverOnFirstPacketReceivedAfterInactive; RtpReceiverObserverOnFirstPacketReceivedAfterImplicitRollback; RtpSenderObserverOnFirstPacketSent; DtmfSenderObserver; EndToEndCallWithEncryptedRtpHeaderExtensions; RotatedVideoWithCVOExtension; EndToEndCallForwardsCsrcs; EndToEndCallCanUpdateCsrcs; NewGetStatsManyAudioAndManyVideoStreams; ReceiverGetStatsForUnsignaledStreamAfterRenegotiation; MediaFlowsAfterEarlyWarmupWithCreateSender; MediaFlowsAfterEarlyWarmupWithAddTransceiver; CanSendRemoteVideoTrack; GetSourcesAudio; GetSourcesVideo; UnsignaledSsrcGetSourcesAudio; UnsignaledSsrcGetSourcesVideo; UnsignaledSsrcGetSourcesNonEmptyIfMediaFlowing; UnsignaledSsrcGetParametersAudio; UnsignaledSsrcGetParametersVideo; GetParametersHasEncodingsBeforeNegotiation; GetParametersHasEncodingsBeforeNegotiation; RtcEventLogOutputWriteCalled; RtcEventLogOutputWriteCalledOnStop; RtcEventLogOutputWriteCalledOnClose; DisableAndEnableAudioPlayout; DisableAudioPlayoutStillGeneratesAudioStats; DisableAndEnableAudioRecording; ImplicitRollbackVisitsStableState; GetParametersHasInitEncodingsBeforeNegotiation; StopTransceiverRemovesDtlsTransports; StopTransceiverStopsAndRemovesTransceivers; EndToEndRtpSenderVideoEncoderSelector; EndToEndRtpSenderVideoEncoderSelectorSwitchCodec; PrAnswerStateTransitions; PrAnswerStateTransitionsAsymmetric; PrAnswerStateTransitionsAsymmetricScrambled; OnlyOnePairWantsCorruptionScorePlumbingShouldFailToGetIt; BothPairsWantCorruptionScorePlumbing; CorruptionScorePlumbingShouldNotWorkWhenEncryptionIsOff; AbsCaptureTimestampShouldBeMeteredCorrectly; PerPeerConnectionHeaderExtensions; CryptexStrippedFromReceivedAnswer; CryptexRenegotiation; FrameTransformerAppliedAfterRemoteOfferRollbackWithSameSsrc; FrameTransformerAppliedToUnsignaledSsrcOfSignaledReceiver.
- **The connection itself, ICE, TURN and channels, not media** (26): IceRoleIsControlledAfterImplicitRollbackOfInitialOffer; Dtls12CipherStatsAndUmaMetrics; IceStatesReachCompletion; IceStatesReachCompletionWithRemoteHostname; IceStateSetupFailure; MAYBE_VerifyBestConnection; EndToEndCallWithIceRenomination; EndToEndConnectionTimeWithTurnTurnPair; OnIceCandidateFlushesGetStatsCache; AddIceCandidateFlushesGetStatsCache; ConnectionStateChangeFlushesGetStatsCache; TurnCustomizerUsedForTurnConnections; TCPUsedForTurnConnections; SSLCertificateVerifierUsedForTurnConnections; IceTransportFactoryUsedForConnections; IceEventsGeneratedAndLoggedInRtcEventLog; RegatherAfterChangingIceTransportType; OnIceCandidateError; OnIceCandidateErrorWithEmptyAddress; OnIceCandidateErrorWithEmptyAddressForTurns; NoMediaLocalToNoMediaRemote; SpedWireTriggerStartsDtlsWithoutRemoteDescription; NoEarlyDtlsStartWhenSpedNotInAnswer; DataChannelEncryptionDowngradeViaBundleDesyncInPrAnswer; BundleEstablishedInPrAnswerThenRemovedInFinalAnswer; RejectLocalPrAnswerWithoutRemoteFingerprintForUnbundledDataChannel.
- **Inside libwebrtc: codecs, RTP and DTLS** (30): EndToEndCallWithTwoVideoTracksDemultiplexedByPayloadType; ReceiverFollowsSsrcChangeOfUnsignaledStream; Aes128Sha1_32_CipherNotUsedWhenOnlyCallerSupported; Aes128Sha1_32_CipherNotUsedWhenOnlyCalleeSupported; Aes128Sha1_32_CipherUsedWhenSupported; NonGcmCipherUsedWhenGcmNotSupported; GcmCipherUsedWhenOnlyGcmSupported; EndToEndCallWithGcmCipher; CodecNamesAreCaseInsensitive; ConcurrentUnsignaledSsrcPackets; H264FmtpSpsPpsIdrInKeyframeParameterUsage; MediaCallWithoutMediaEngineFails; AudioPacketLossCausesNack; VideoPacketLossCausesNack; MungeOfferCodecAndReOfferWorks; MungeOfferCodecAndReOfferWorksWithSetCodecPreferencesIsAFootgun; SensibleRtxWithDuplicateCodecs; MungeRawPacketizationChangesSubsequentSections; OfferAnswerWithAddTrackAndTweak; OfferAnswerWithAddTransceiver; DtlsPqc; DtlsPqcFieldTrial; MungeOfferCodecAndReOfferCausesNoDuplicateId; MungeOfferCodecWithNonsenseFailsAtSetLocalDescription; EndToEndAudioCallWithSsrcZero; EndToEndVideoCallWithSsrcZero; EndToEndVideoCallWithRtxSsrcZero; EndToEndVideoCallWithFlexfecSsrcZero; UnsignaledSsrcZeroTransitionsToSignaledSsrcZero; InactiveRemoteOfferWithSsrcDoesNotPlayOrDecodeMedia.
- **Plan B and old statistics, which are gone or going** (11): GetAudioOutputLevelStatsWithOldStatsApi; GetAudioInputLevelStatsWithOldStatsApi; GetBytesReceivedStatsWithOldStatsApi; GetBytesSentStatsWithOldStatsApi; OldGetStatsAssociatesTrackIdForManyMediaSections; GetStatsForUnsignaledStreamWithOldStatsApi; EndToEndCallWithDtls10; Dtls10CipherStatsAndUmaMetrics; CallerDtls12ToCalleeDtls10; CallerDtls10ToCalleeDtls12; TwoVideoUnifiedPlanToNoMediaPlanB.

### `pc/peer_connection_rtp_unittest.cc`, 104 cases

| Case | Ours |
|---|---|
| AddTrackWithoutStreamFiresOnAddTrack | `UpstreamMediaTests.offersCanLeaveOutWhoseItIs` |
| AddTrackWithStreamFiresOnAddTrack | `UpstreamMediaTests.offersCanLeaveOutWhoseItIs` |
| RemoveTrackWithoutStreamFiresOnRemoveTrack | `UpstreamMediaTests.offersTurnMediaAround`<br>page: "several voices play" |
| RemoveTrackWithStreamFiresOnRemoveTrack | `UpstreamMediaTests.mediaEndsAndComesBack` |
| RemoveTrackWithSharedStreamFiresOnRemoveTrack | `UpstreamMediaTests.mediaEndsAndComesBack` |
| RemoteStreamIdChangesFiresOnRemoveAndOnAddTrack | page: "a line that goes to somebody else is a new track"<br>`GroupTests.followsWhoComesAndGoes` |
| AddTransceiverCallsOnTrack | `UpstreamMediaTests.aCallGoesBothWays` |
| ReofferDoesNotCallOnTrack | `UpstreamMediaTests.mediaFlowsThroughIceRestarts` |
| SetDirectionCallsOnTrack | page: "a track comes once its line sends, and stays the same while that goes on" |
| SetDirectionHoldCallsOnTrackTwice | `UpstreamMediaTests.offersTurnMediaAround` |
| ChangeMsidWhileReceiving | page: "a line that goes to somebody else is a new track" |
| ReceiverGainingStreamInAnswerCallsOnTrackAgain | page: "a track whose stream only gets a name later is a new one" |
| AddTrackWithoutStreamAddsReceiver | `UpstreamMediaTests.offersCanLeaveOutWhoseItIs` |
| AddTrackWithStreamAddsReceiver | `UpstreamMediaTests.offersCanLeaveOutWhoseItIs` |
| RemoveTrackWithoutStreamRemovesReceiver | `UpstreamMediaTests.offersTurnMediaAround`<br>page: "several voices play" |
| RemoveTrackWithStreamRemovesReceiver | `UpstreamMediaTests.mediaEndsAndComesBack` |
| RemoveTrackWithSharedStreamRemovesReceiver | `UpstreamMediaTests.mediaEndsAndComesBack` |
| UnsignaledSsrcCreatesReceiverStreams | `UpstreamMediaTests.offersCanLeaveOutWhoseItIs` |
| DISABLED_RemoteStreamIdChangesUpdatesReceiver | page: "a line that goes to somebody else is a new track" |
| MultipleRemoteSendersWithoutStreamParamIdAddsMultipleReceivers | `UpstreamMediaTests.twoVideosAreToldApart` |
| CanClosePeerConnectionWithoutCrashing (**a find**: the tracks outlived it by a moment) | `UpstreamMediaTests.closesWhileFramesCome` |
| AddRemoveAddTrackOffersWorksAudio | `UpstreamMediaTests.mediaEndsAndComesBack` |
| AddRemoveAddTrackOffersWorksVideo | `UpstreamMediaTests.mediaEndsAndComesBack` |
| SetLocalDescriptionWorksAfterRepeatedAddRemove | `UpstreamMediaTests.offersTurnMediaAround` |
| UnifiedPlanTalkingToOurself | `UpstreamMediaTests.mediaGoesOneWay` |
| RejectedSectionInRemoteAnswerDoesNotFireOnTrack | page: "an answer that turns a line down brings no track" |

- **Our app says what it takes before it connects, each offer gets its answer, and there are no provisional ones** (5): ApplyTwoRemoteOffersWithNoAnswerResultsInOneAddTrackEvent; ApplyRemoteOfferAddThenRemoteOfferRemoveResultsInOneRemoveTrackEvent; ChangeDirectionInAnswerResultsInRemoveTrackEvent; SetLocalDescriptionWorksAfterRepeatedAddRemoveWithRemoteReject; StoppedTransceiverInRemoteAnswerDoesNotFireOnTrack.
- **Inside libwebrtc: codecs, RTP and DTLS** (12): AudioGetParametersHasHeaderExtensions; VideoGetParametersHasHeaderExtensions; TracksDoNotEndWhenSsrcChanges; SendParamsCorrectWhenSendCodecChanges; SendCodecsAreAppliedBeforeOnSignalingChangeWhenStartingWithLocalOffer; SendCodecsAreAppliedBeforeOnSignalingChangeWhenStartingWithRemoteOffer; SendParamsCorrectWhenContentHintChanges; CacheMismatchWhenEncoderSelectorChanges; SendParamsCorrectWhenEncoderFallback; SetParametersSucceedsAfterEncoderFallback; SetParametersAsyncSucceedsAfterEncoderFallback; CacheInvalidatedWhenScalabilityModeChangesOnEncoderSwitch.
- **Only about JavaScript's or C++'s own objects** (51): StatesCorrelateWithSetRemoteDescriptionCall; LegacyObserverOnSuccess; LegacyObserverNotCalledIfPeerConnectionDereferenced; PeerConnectionHasNoTransceivers; AddTransceiverHasCorrectInitProperties; AddAudioTransceiverCreatesAudioSenderAndReceiver; AddAudioTransceiverCreatesVideoSenderAndReceiver; AddTransceiverShowsInLists; AddTransceiverWithDirectionIsReflected; AddTransceiverWithTrackCreatesSenderWithTrack; AddTransceiverTwiceWithSameTrackCreatesMultipleTransceivers; AddTransceiverWithInvalidKindReturnsError; AddTransceiverErrorIfClosed; AddAudioTrackCreatesAudioSender; AddVideoTrackCreatesVideoSender; AddFirstTrackCreatesTransceiver; AddTrackReusesTransceiver; TwoAddTrackCreatesTwoTransceivers; AddTrackReusesTransceiverOfType; AddTrackDoesNotReuseTransceiverOfWrongType; AddTrackReusesFirstMatchingTransceiver; AddTrackChangesDirectionFromInactiveToSendOnly; AddTrackChangesDirectionFromRecvOnlyToSendRecv; AddTrackCreatesSenderWithTrackId; AddTrackErrorIfClosed; AddTrackErrorIfTrackAlreadyHasSender; RemoveTrackClearsSenderTrack; RemoveTrackChangesDirectionFromSendRecvToRecvOnly; RemoveTrackChangesDirectionFromSendOnlyToInactive; RemoveTrackWithNullSenderTrackIsNoOp; RemoveTrackErrorIfClosed; RemoveTrackNoErrorIfTrackAlreadyRemoved; CreateOfferSameTrackLabel; CreateAnswerSameTrackLabel; AddRemoveAddTrackGeneratesNewSenderId; RenegotiationNeededAfterTransceiverSetDirection; NoRenegotiationNeededAfterTransceiverSetSameDirection; NoRenegotiationNeededAfterSetDirectionOnStoppedTransceiver; CheckStoppedCurrentDirectionOnStoppedTransceiver; CheckForInvalidStateOnStoppingTransceiver; CheckForInvalidStateOnStoppedTransceiver; CheckForTypeErrorForStoppedOnTransceiver; SetLocalDescriptionWithStoppedMediaSection; StopAndNegotiateCausesTransceiverToDisappear; CreateTwoSendersWithSameTrack; ChangeAssociatedStreamsTriggersRenegotiation; ChangedAssociatedStreamsSurviveRenegotiation; StoppedTransceiverIsRemovedBeforeOnSignalingChangeForLocalAnswer; OnRemoveTrackFiresAfterOnSignalingChangeForLocalAnswer; TransceiverStoppedByStreamObserverDuringRemoteOfferKeepsTrackEnded; KeptRemoteCandidatesAreAddedBeforeOnSignalingChange.
- **Sending several sizes from this side, for which there is no API** (7): AddTrackWithSendEncodingDoesNotReuseTransceiver; CheckForUnsupportedEncodingParameters; CheckForInvalidEncodingParameters; DefaultsMissingScaleResolutionDownByToOne; DefaultsScaleResolutionDownByToPowersOfTwo; DefaultsScaleResolutionDownByBeforeTrimmingEncodings; SendEncodingsPassedToSender.
- **Plan B and old statistics, which are gone or going** (3): PlanBOfferToUnifiedPlanAnswer; UnifiedPlanToPlanBAnswer; PureUnifiedPlanToUs.

### `pc/peer_connection_media_unittest.cc`, 70 cases

| Case | Ours |
|---|---|
| AudioVideoOfferAnswerCreateSendRecvStreams | `UpstreamMediaTests.aCallGoesBothWays` |
| StoppedRemoteTransceiversRemovesMediaChannels | `UpstreamMediaTests.mediaEndsAndComesBack` |
| EmptyRemoteOfferRemovesRecvStreams | `UpstreamMediaTests.offersTurnMediaAround` |
| NewStreamInRemoteOfferAddsRecvStreams | `UpstreamMediaTests.linesCanComeLittleByLittle` |
| NewStreamInLocalAnswerAddsSendStreams | `UpstreamMediaTests.offersTurnMediaAround` |
| CreateAnswerWithNoStreamsAndDefaultOptionsDoesNotReject | `UpstreamMediaTests.mediaGoesOneWay`<br>`UpstreamMediaTests.answersHaveWhatBothWant` |
| VerifyDirection (of offers) | page: "an offer has a line for each kind of media that is wanted, and none otherwise" |
| VerifyDirection (of answers) | `UpstreamMediaTests.answersHaveWhatBothWant` |
| OfferHasDifferentDirectionForAudioVideo | page: "an offer has a line for each kind of media that is wanted, and none otherwise" |
| AnswerHasDifferentDirectionsForAudioVideo | `UpstreamMediaTests.answersHaveWhatBothWant` |
| SetCodecPreferencesVideoCodecsNegotiation (as far as the library uses it, to leave out H.265) | `VideoViewTest.leavesOutH265` |

- **Sending several sizes from this side, for which there is no API** (2): SimulcastOffer; SimulcastAnswer.
- **Only about JavaScript's or C++'s own objects** (5): StoppedLocalTransceiversRemovesMediaChannels; EmptyLocalAnswerRemovesSendStreams; VerifyRejected; AnswerHasSameMidsAsOffer; ReOfferHasSameMidsAsFirstOffer.
- **Failures and packetizations that can't be had from outside** (8): RawPacketizationNotSetInOffer; RawPacketizationSetInOfferAndAnswer; RawPacketizationNotSetInAnswerWhenNotSetInOffer; FailToSetRemoteAnswer; FailToSetLocalAnswer; MediaEngineErrorPropagatedToClients; FailToApplyDescriptionIfVideoEncoderHasEverFailed; OnRemoveTrackDoesNotFireWhenLocalAnswerFailsToApply.
- **Inside libwebrtc: codecs, RTP and DTLS** (44): CreateOfferWithNoVoiceActivityDetectionIncludesNoComfortNoiseCodecs; CreateOfferWithVoiceActivityDetectionIncludesComfortNoiseCodecs; CreateAnswerWithVoiceActivityDetectionIncludesNoComfortNoiseCodecs; CreateAnswerWithNoVoiceActivityDetectionIncludesNoComfortNoiseCodecs; SetRemoteDescriptionFailsWithDuplicateMids; RedFmtpPayloadTypeReassigned; RedFmtpPayloadTypeNoFmtpMatchNoFmtp; RedFmtpPayloadTypeNoFmtpNoMatchFmtp; RedFmtpPayloadTypeMustMatchBaseCodecs; RedFmtpPayloadMixed; RedFmtpPayloadDifferentRedundancy; SetCodecPreferencesAudioMissingRecvCodec; SetCodecPreferencesAudioRejectsVideoCodec; SetCodecPreferencesAudioRejectsOnlyRtxRedFec; SetCodecPreferencesAllAudioCodecs; SetCodecPreferencesResetAudioCodecs; SetCodecPreferencesAudioRemovingOpusDropsRed; SetCodecPreferencesAudioRemovingOpusDropsRedInAnswer; SetCodecPreferencesVideoRejectsAudioCodec; SetCodecPreferencesVideoRejectsOnlyRtxRedFec; SetCodecPreferencesAllVideoCodecs; SetCodecPreferencesResetVideoCodecs; SetCodecPreferencesVideoCodecDuplicatesRemoved; SetCodecPreferencesVideoWithRtx; SetCodecPreferencesVideoCodecsNegotiationReverseOrder; SetCodecPreferencesVoiceActivityDetection; SetCodecPreferencesAvoidsPayloadTypeConflictInOffer; SetCodecPreferencesAvoidsPayloadTypeConflictInAnswer; SetCodecPreferencesAvoidsPayloadTypeConflictInSubsequentOffer; SetCodecPreferencesWithSendAndReceiveLevelsOfCodec; SetCodecPreferencesRecvOnlyCodecOnSendOnlyTransceiver; SetCodecPreferencesVideoNoRtx; RepeatedRenegotiationDoesNotExhaustPayloadTypes; RepeatedRenegotiationDoesNotExhaustPayloadTypesBalancedBundle; AnswerWithHardwareCodecMatrixUnderPayloadTypePressure; ReofferKeepsPayloadTypeWhenAnswerUsesOtherCodecVariant; ReofferKeepsPayloadTypeWhenAnswerUsesOtherAv1Profile; ReofferKeepsPayloadTypeWhenAnswerHasNoBundle; ReofferKeepsPayloadTypeWhenAnswerHasNoBundleAndAudioIsFirst; ReofferKeepsPayloadTypeWhenFirstMediaSectionIsRecycled; ReofferKeepsPayloadTypeWhenVideoMediaSectionIsReplaced; ReofferKeepsPayloadTypesOfUnbundledMediaSection; ReofferSucceedsWhenPayloadTypesRunOut; VideoBeforeAudioDoesNotTakeDefaultAudioPayloadTypes.

### `pc/peer_connection_simulcast_unittest.cc`, 22 cases

| Case | Ours |
|---|---|
| ServerSendsOfferToReceiveSimulcast (the web view agrees to all sizes by itself, and pictures come) | `UpstreamMediaTests.aServerMayWantSeveralSizes` |

- **Sending several sizes from this side, for which there is no API** (21): CanCreateTransceiverWithRid; CanCreateTransceiverWithSimulcast; RidsAreAutogeneratedIfNotProvided; MustSupplyAllOrNoRidsInSimulcast; ChecksForIllegalRidValues; SingleRidIsRemovedFromSessionDescription; SimulcastLayersRemovedFromTail; SimulcastAppearsInSessionDescription; SimulcastLayersAreSetInSender; PausedSimulcastLayersAreDisabledInSender; SimulcastRejectedRemovesExtraLayers; RejectedSimulcastLayersAreDeactivated; TransceiverIsNotRecycledWithSimulcast; ParametersAreInvalidatedWhenLayersChange; NegotiationDoesNotInvalidateParameterTransactions; NegotiationDoesNotHaveRidExtensionFails; SimulcastAudioRejected; SimulcastSldModificationRejected; NoRtpExtensionIdReassignmentWhenAddingTransceiver; MungedLocalOfferWithFewerLayers; MungedLocalOfferWithFewerLayersAfterRollback.

### `pc/peer_connection_end_to_end_unittest.cc`, 2 cases

| Case | Ours |
|---|---|
| Call | `UpstreamMediaTests.aCallGoesBothWays` |

- **Inside libwebrtc: codecs, RTP and DTLS** (1): CallWithCustomCodec.

### `pc/peer_connection_stability_integrationtest.cc`, 3 cases

- **Inside libwebrtc: codecs, RTP and DTLS** (3): BasicOfferAnswerPayloadTypesStable; DISABLED_BasicOfferAnswerPayloadTypesStable; DumpAsResultingCodecListProducesExpectedOutput.

### `pc/peer_connection_signaling_unittest.cc`, 14 cases

- **Inside libwebrtc: codecs, RTP and DTLS** (3): ReceiveFlexFec; ReceiveFlexFecReoffer; RtxReofferApt.
- **Closes from within a callback, which an app of the library never runs in** (10): TeardownInOnRenegotiationNeededDuringAddTrack; TeardownInOnAddTrackStopsSubsequentTracks; TeardownInOnRemoveTrackStopsSubsequentRemovals; TeardownInOnAddStreamStopsSubsequentStreams; TeardownInOnRemoveStreamStopsSubsequentStreams; TeardownInOnRenegotiationNeededDuringLocalStreamChange; TeardownInOnNegotiationNeededEventDuringAddTransceiver; TeardownInOnTrackStopsSubsequentTracks; TeardownInOnRemoveTrackDuringRollback; TeardownInOnRemoveTrackDuringSetLocalAnswer.
- **The library offers when the app asks it to, without this event** (1): NoRenegotiationNeededWhileSettingOfferThatRejectsMSection.

### `pc/peer_connection_jsep_unittest.cc`, 75 cases

| Case | Ours |
|---|---|
| SetRemoteOfferCreatesTransceivers | `UpstreamMediaTests.aCallGoesBothWays` |
| CreateAnswerNegotiatesDirection | `UpstreamMediaTests.answersHaveWhatBothWant` |
| SetRemoteAnswerUpdatesCurrentDirection (sending depends on it) | `UpstreamMediaTests.anAnswerTurnsDownMedia` |
| ChangeDirectionFromRecvOnlyToSendRecvDoesNotBreakVideoNegotiation | `UpstreamMediaTests.offersTurnMediaAround` |
| ChangeDirectionFromRecvOnlyToSendRecvDoesNotBreakAudioNegotiation | `UpstreamMediaTests.offersTurnMediaAround` |
| SettingTransceiverInactiveDoesNotStopIt | `UpstreamMediaTests.offersTurnMediaAround` |
| StoppingTransceiverInOfferStopsTransceiverOnRemoteSide (the track is gone) | `UpstreamMediaTests.mediaEndsAndComesBack` |
| CurrentLocalAndCurrentRemoteRejected (the other side does it) | `UpstreamMediaTests.mediaEndsAndComesBack` |
| AudioTrackAddedAfterDataSectionInReoffer (the other side does it) | `UpstreamMediaTests.mediaJoinsAConnectionWithChannelsOnly` |
| LegacyNoMidAudioVideoOffer | `UpstreamMediaTests.linesCanHaveNoNames` |
| LegacyNoMidAudioVideoAnswer | `UpstreamMediaTests.linesCanHaveNoNames` |
| SetRemoteOfferWithOneTrackNoStreamFiresOnAddTrack | `UpstreamMediaTests.offersCanLeaveOutWhoseItIs` |
| SetRemoteOfferWithOneTrackOneStreamFiresOnAddTrack | `GroupTests.followsWhoComesAndGoes` |
| SetRemoteOfferWithOneTrackTwoStreamFiresOnAddTrack (we give the first) | page: "a track of two streams has the id of the first" |

- **What a web view writes into its own descriptions, which the library sends on as it is** (15): EmptyInitialOffer; AudioOnlyInitialOffer; VideoOnlyInitialOffer; MediaSectionsInInitialOfferOrderedCorrectly; MediaSectionsInInitialOfferHaveDifferentMids; SetLocalEmptyOfferCreatesNoTransceivers; CreateAnswerHasSameMidsAsOffer; OfferAnswerWithChangedMids; AddingTrackWithAddTrackSpecifiesTrackId; AddingTrackWithAddTransceiverSpecifiesRandomTrackId; NoMsidInOfferIfTransceiverDirectionHasNoSend; NoMsidInAnswerIfNoRespondingTracks; IncludeMsidEvenIfDirectionHasChanged; RtpReceiverCreatedBySetRemoteDescriptionHasGeneratedTrackId; RtpReceiverCreatedBySetRemoteDescriptionHasSignaledTrackIdWhenDisabled.
- **The library adds its lines before the first offer, and ends none** (21): StoppedTransceiverHasNoMediaSectionInInitialOffer; SetRemoteOfferReusesTransceiverFromAddTrack; SetRemoteOfferDoesNotReuseTransceiverIfDirectionSendOnly; SetRemoteOfferDoesNotReuseTransceiverFromAddTransceiver; SetRemoteOfferDoesNotReuseTransceiverOfWrongType; SetRemoteOfferDoesNotReuseStoppedTransceiver; SetRemoteOfferReusesTransceiversOfBothTypes; CreateAnswerRejectsStoppedTransceiver; ReOfferMediaSectionForAssociatedStoppedTransceiverIsRejected; CreateOfferDoesNotRecycleMediaSectionIfFirstStopped; RecycleMediaSectionWhenStoppingTransceiverOnAnswerer; CreateOfferRecyclesWhenOfferingTwice; CurrentRemoteOnlyRejected; CurrentLocalOnlyRejected; PendingLocalRejectedAndNoRemote; PendingLocalRejectedAndNotRejectedRemote; LocallyRejectedTransceiverDoesNotCrash; PendingRemoteRejectedAndNoLocal; PendingRemoteRejectedAndNotRejectedLocal; RemoveMsidIfTransceiverStopped; CurrentDirectionResetWhenRtpTransceiverStopped.
- **Only about JavaScript's or C++'s own objects** (4): SetLocalOfferSetsTransceiverMid; SetLocalAnswerUpdatesCurrentDirection; RtpReceiverCreatedBeforeSetRemoteDescriptionKeepsId; SetRemoteOfferWithTwoTracksSameStreamFiresOnAddTrack.
- **Audio alone, which is less than both** (2): LegacyNoMidAudioOnlyOffer; LegacyNoMidAudioOnlyAnswer.
- **Rolls back, which the library does with an offer of the other side's that the web view can't answer; the page test 'the microphone moves to the line the other side listens in now, and back if that offer is refused' has what matters of it** (17): RollbackRemovesTransceiver; RollbackKeepsTransceiverAndClearsMid; RollbackKeepsTransceiverAfterAddTrackEvenWhenTrackIsNulled; RollbackRestoresMid; RollbackRestoresMidAndRemovesTransceiver; RollbackHasNoEffectOnStableTransceivers; ImplicitlyRollbackTransceiversWithSameMids; RollbackLocalDirectionChange; RollbackRemoteDirectionChange; RollbackRestoresFiredDirectionAndOnTrackCanFireAgain; RollbackFromInactiveToReceivingMakesOnTrackFire; RollbackRestoringStreamMakesOnTrackFire; RollbackOfLocalOfferAfterLocalAnswerKeepsSender; RollbackMultipleStreamChanges; RollbackFollowedByAddTrack; RollbackAfterSetParametersDoesNotStopAudio; OfferRollbackRemoveReoffer.
- **Sending several sizes from this side, for which there is no API** (2): RollbackRestoresInitSendEncodings; RollbackDoesNotAffectSendEncodings.

### `pc/peer_connection_interface_unittest.cc`, 64 cases

| Case | Ours |
|---|---|
| SdpWithMsidWithoutSsrcCreatesDefaultStream (the stream has its id) | `UpstreamMediaTests.offersCanLeaveOutWhoseItIs` |
| RecvonlyDescriptionDoesntCreateStream | `UpstreamMediaTests.offersTurnMediaAround` |
| OnAddTrackCallback | `UpstreamMediaTests.aCallGoesBothWays` |

- **Inside libwebrtc: codecs, RTP and DTLS** (4): CnameGenerationInOffer; CnameGenerationInAnswer; SsrcInOfferAnswer; ReceiveUpdatedAudioOfferWithBadCodecs.
- **Plan B and old statistics, which are gone or going** (33): AddStreams; AddedStreamsPresentInOffer; AddTrackRemoveTrack; AttachmentIdIsSetOnAddStream; CreateOfferAnswerWithInvalidStream; AddTrackAfterAddStream; RemoveTrackAfterAddStream; CreateSenderWithStream; CreateSubsequentInactiveOffer; UpdateRemoteStreams; AddRemoveTrackFromExistingRemoteMediaStream; RemoveTrackThenRejectMediaContent; SdpWithoutMsidCreatesDefaultStream; SendOnlySdpWithoutMsidCreatesDefaultStream; RemoveAlreadyGoneRemoteStream; SdpWithoutMsidAndStreamsCreatesDefaultStream; SdpWithMsidDontCreatesDefaultStream; DefaultTracksNotDestroyedAndRecreated; VerifyDefaultStreamIsNotRecreated; SdpWithEmptyMsidAndSsrcCreatesDefaultStreamId; LocalDescriptionChanged; AddLocalStreamAfterLocalDescriptionChanged; ChangeSsrcOnTrackInLocalSessionDescription; SignalSameTracksInSeparateMediaStream; CreateOfferWithOfferToReceiveConstraints; CreateAnswerWithOfferToReceiveConstraints; CreateOfferFailsWithInvalidOfferToReceiveAudio; CreateOfferFailsWithInvalidOfferToReceiveVideo; CreateOfferWithAudioVideoOptions; CreateOfferWithAudioOnlyOptions; CreateOfferWithVideoOnlyOptions; CreateOfferWithDefaultOfferAnswerOptions; MediaStreamAddTrackRemoveTrackRenegotiate.
- **Sending several sizes from this side, for which there is no API** (1): AddTrackWithSendEncodings.
- **What a web view writes into its own descriptions, which the library sends on as it is** (2): AddTrackWithoutStream; CreateSubsequentRecvOnlyOffer.
- **Asks for the stats of one track, and the library asks for all** (4): AddTrackBeforeConnecting; GetStatsForSpecificTrack; GetStatsForVideoTrack; GetStatsForInvalidTrack.
- **Only about JavaScript's or C++'s own objects** (1): AttachmentIdIsSetOnAddTrack.
- **Changes what this side takes later on, and an app says that before it connects** (2): RenegotiateAudioOnly; RejectMediaContent.
- **The API has nothing like it** (14): SetBitrateWithoutMinSucceeds; SetBitrateNegativeMinFails; SetBitrateCurrentLessThanMinFails; SetBitrateCurrentNegativeFails; SetBitrateOnNetworkThreadSucceeds; SetBitrateMaxLessThanCurrentFails; SetBitrateMaxLessThanMinFails; SetBitrateMaxNegativeFails; SetBitrateCurrentLessThanImplicitMin; SetBitrateAfterCloseFails; ExtmapAllowMixedIsConfigurable; RtpSenderSetDegradationPreferenceWithoutEncodings; TestDisablePrerendererSmoothingTrue; TestEnableExperimentCpuLoadEstimator.

## WebRTC's tests for Android, `sdk/android/instrumentationtests/src/org/webrtc/` there

### `PeerConnectionEndToEndTest.java`, 8 cases

| Case | Ours |
|---|---|
| testCompleteSession | `UpstreamMediaTests.aCallGoesBothWays` |
| testTrackRemovalAndAddition | `UpstreamMediaTests.mediaEndsAndComesBack` |
| testRemoteStreamUpdatedWhenTracksAddedOrRemoved | `UpstreamMediaTests.linesCanComeLittleByLittle`<br>`GroupTests.followsWhoComesAndGoes` |
| testRollback (**a find**) | `UpstreamMediaTests.mediaFlowsWhenBothOfferAtOnce` |

- **The connection itself, ICE, TURN and channels, not media** (4): testDataChannelOnlySession; testSetConfigurationUnchangedAfterSetLocalDescription; testSurfaceIceCandidatesBeforeIceGatheringStateComplete; testSurfaceIceCandidatesWhenIceTransportTypeChanged.

### `RtpSenderTest.java`, 1 case

- **Only its own getter and setter** (1): testSetDegradationPreference.

### `RtpTransceiverTest.java`, 1 case

- **Sending several sizes from this side, for which there is no API** (1): testSetRidInSimulcast.

### `SurfaceViewRendererOnMeasureTest.java`, 2 cases

- **Our view takes the room its layout gives it, whatever the video is** (2): testNoFrame; testFrame1280x720.

### `EglRendererTest.java`, 7 cases

| Case | Ours |
|---|---|
| testRecreateSurface (a view that leaves the screen and comes back on another) | `VideoViewTest.showsTheOtherSidesVideoWhereverItsViewsAre` |

- **An app gets no frames** (6): testAddFrameListener; testAddFrameListenerBitmap; testAddFrameListenerBitmapScale; testFrameListenerNotCalledWithOldFrames; testRemoveFrameListenerNotRacy; testFrameListenersFpsReduction.

### `RendererCommonTest.java`, 10 cases

| Case | Ours |
|---|---|
| testDisplaySizePerfectFit | `VideoViewTest.fitsPicturesOfAnyShape` |
| testLandscapeVideoInPortraitDisplay (but for `BALANCED`, which we have not) | `VideoViewTest.fitsPicturesOfAnyShape` |
| testPortraitVideoInLandscapeDisplay (the same) | `VideoViewTest.fitsPicturesOfAnyShape` |
| testFourToThreeVideoInSixteenToNineDisplay (the same) | `VideoViewTest.fitsPicturesOfAnyShape` |

- **OpenGL, and sizes of nothing: the web view does the fitting** (6): testDisplaySizeNoFrame; testDisplaySizeDegenerateAspectRatio; testZeroDisplaySize; testLayoutMatrixDefault; testLayoutMatrixMirror; testLayoutMatrixScale.

### `PeerConnectionTest.java`, 4 cases

- **Only about JavaScript's or C++'s own objects** (4): testDisposeTrackInCallbackDuringLegacyGetStats; testDisposeTrackInCallbackDuringSetTrack; testDisposeTrackInCallbackDuringSetEnabled; testDisposeTrackInCallbackDuringTeardownStartedInCallback.

## web-platform-tests, `webrtc/` at 970f4ae8f727

### `RTCDTMFSender-insertDTMF.https.html`, 7 cases

- **The API has nothing like it** (7): insertDTMF() should succeed if tones contains valid DTMF characters; insertDTMF() should throw InvalidCharacterError if tones contains invalid DTMF characters; insertDTMF() should throw InvalidStateError if transceiver is stopped; insertDTMF() should throw InvalidStateError if transceiver.currentDirection is recvonly; insertDTMF() should throw InvalidStateError if transceiver.currentDirection is inactive; insertDTMF() should set toneBuffer to provided tones normalized, with old tones overridden; insertDTMF() after remove and close should reject.

### `RTCDTMFSender-ontonechange-long.https.html`, 1 case

- **The API has nothing like it** (1): the only case.

### `RTCDTMFSender-ontonechange.https.html`, 6 cases

- **The API has nothing like it** (6): insertDTMF('') should not fire any tonechange event, including for '' tone; Setting transceiver.currentDirection to recvonly in the middle of tonechange events should stop future tonechange events from firing; DTMF playout task steps are queued without any timer; Tone change event constructor works; Tone change event with unexpected name should not crash; Tone change event init optional parameters.

### `RTCPeerConnection-add-track-no-deadlock.https.html`, 1 case

- **Only about JavaScript's or C++'s own objects** (1): RTCPeerConnection addTrack does not deadlock.

### `RTCPeerConnection-addTrack.https.html`, 12 cases

| Case | Ours |
|---|---|
| Adding more tracks does not generate more candidates if bundled | `UpstreamMediaTests.mediaJoinsAConnectionWithChannelsOnly` |

- **Only about JavaScript's or C++'s own objects** (11): addTrack when pc is closed should throw InvalidStateError; addTrack with single track argument and no stream should succeed; addTrack with single track argument and single stream should succeed; addTrack with single track argument and multiple streams should succeed; Adding the same track multiple times should throw InvalidAccessError; addTrack with existing sender with null track, same kind, and recvonly direction should reuse sender; addTrack with existing sender that has not been used to send should reuse the sender; addTrack with existing sender that has been used to send should create new sender; addTrack with existing sender with null track, different kind, and recvonly direction should create new sender; Calling addTrack while sRD(offer) is pending should allow the new remote transceiver to be the same one that addTrack creates; When addTrack is called while sRD is in progress, and both addTrack and sRD add a transceiver of different media types, the addTrack transceiver should come first, and then the sRD transceiver.

### `RTCPeerConnection-addTransceiver-renegotiation.https.html`, 4 cases

| Case | Ours |
|---|---|
| Video flows to RTCPeerConnection's second transceiver added through renegotiation, with first transceiver also sending | `UpstreamMediaTests.linesCanComeLittleByLittle` |
| Audio flows to RTCPeerConnection's second transceiver added through renegotiation, with first transceiver also sending | `UpstreamMediaTests.linesCanComeLittleByLittle` |
| Video flows to RTCPeerConnection's second transceiver added through renegotiation, with first transceiver inactive | `UpstreamMediaTests.theFirstLineCanEnd`<br>`GroupTests.followsWhoComesAndGoes` |
| Audio flows to RTCPeerConnection's second transceiver added through renegotiation, with first transceiver inactive | `GroupTests.followsWhoComesAndGoes` |

### `RTCPeerConnection-addTransceiver.https.html`, 14 cases

- **Only about JavaScript's or C++'s own objects** (8): addTransceiver() with string argument as invalid kind should throw TypeError; addTransceiver('audio') should return an audio transceiver; addTransceiver('video') should return a video transceiver; addTransceiver() with direction sendonly should have result transceiver.direction be the same; addTransceiver() with direction inactive should have result transceiver.direction be the same; addTransceiver() with invalid direction should throw TypeError; addTransceiver(track) should have result with sender.track be given track; addTransceiver(track) multiple times should create multiple transceivers.
- **Sending several sizes from this side, for which there is no API** (6): addTransceiver("${kind}") with rid containing invalid non-alphanumeric characters should throw TypeError; addTransceiver("${kind}") with rid longer than 16 characters should throw TypeError; addTransceiver("${kind}") with duplicate rids should throw TypeError; addTransceiver("${kind}") with valid rid value should succeed; addTransceiver("${kind}") with multiple rid values should succeed; addTransceiver("${kind}") with valid sendEncodings should succeed.

### `RTCPeerConnection-capture-video.https.html`, 1 case

- **What a page sends of its own; an app gives pictures, which `UpstreamMediaTests` sends throughout** (1): Capturing a video element and sending it via PeerConnection.

### `RTCPeerConnection-getTransceivers.html`, 1 case

- **Only about JavaScript's or C++'s own objects** (1): Initial peer connection should have list of zero senders, receivers and transceivers.

### `RTCPeerConnection-ontrack.https.html`, 8 cases

| Case | Ours |
|---|---|
| setRemoteDescription should trigger ontrack event when the MSID of the stream is is parsed. | `UpstreamMediaTests.offersCanLeaveOutWhoseItIs`<br>`GroupTests.followsWhoComesAndGoes` |
| setRemoteDescription() with m= line of recvonly direction should not trigger track event | `UpstreamMediaTests.answersHaveWhatBothWant` |
| addTrack() should cause remote connection to fire ontrack when setRemoteDescription() | `UpstreamMediaTests.aCallGoesBothWays` |
| addTransceiver('video') should cause remote connection to fire ontrack when setRemoteDescription() | `UpstreamMediaTests.aCallGoesBothWays` |
| addTransceiver() with inactive direction should not cause remote connection to fire ontrack when setRemoteDescription() | `UpstreamMediaTests.answersHaveWhatBothWant`<br>page: "a track comes once its line sends, and stays the same while that goes on" |
| ontrack should not fire for rejected media sections | `UpstreamMediaTests.mediaEndsAndComesBack`<br>page: "an answer that turns a line down brings no track" |

- **Only about JavaScript's or C++'s own objects** (2): Using offerToReceiveAudio and offerToReceiveVideo should only cause a ${type} track event to fire, if ${type} was the only type negotiated; addTransceiver order of kinds is retained in ontrack at the receiver.

### `RTCPeerConnection-relay-canvas.https.html`, 1 case

- **An app can't pass a track on** (1): Two PeerConnections relaying a canvas source.

### `RTCPeerConnection-remote-track-currentTime.https.html`, 4 cases

- **Only about JavaScript's or C++'s own objects** (4): currentTime advances for receive audio track of active sender; currentTime advances for receive video track of active sender; currentTime advances for receive audio track of inactive sender; currentTime advances for receive video track of inactive sender.

### `RTCPeerConnection-remote-track-mute.https.html`, 6 cases

| Case | Ours |
|---|---|
| ontrack: track goes from muted to unmuted (here, `size` goes from null to that of the pictures) | `UpstreamMediaTests.aCallGoesBothWays`<br>`VideoViewTest.showsTheOtherSidesVideoWhereverItsViewsAre` |
| Changing transceiver direction to 'inactive' mutes the remote track | `UpstreamMediaTests.offersTurnMediaAround` |
| Changing transceiver direction to 'sendrecv' unmutes the remote track | `UpstreamMediaTests.offersTurnMediaAround` |
| transceiver.stop() on one side (without renegotiation) causes mute events on the other (here, pictures that stop) | `VideoViewTest.saysWhenPicturesStopAndEnd` |
| pc.close() on one side causes mute events on the other | `UpstreamMediaTests.closesWhileFramesCome` |

- **Only about JavaScript's or C++'s own objects** (1): No mute event fires on a stopped transceiver's track when remote renegotiates to recvonly.

### `RTCPeerConnection-remote-track-properties.https.html`, 7 cases

- **Only about JavaScript's or C++'s own objects** (7): case 1; Track label for video; Track label for audio; Remote video track and stream; Remote audio track and stream; Remote audio track ID is different on different PCs; Remote video track ID is different on different PCs.

### `RTCPeerConnection-remote-track-unmute-after-rollback.https.html`, 1 case

- **Both sides make the first offer, and an app says which of them does** (1): Remote tracks unmute on the polite peer after implicit rollback of the initial offer.

### `RTCPeerConnection-removeTrack.https.html`, 14 cases

- **Only about JavaScript's or C++'s own objects** (14): addTransceiver - Calling removeTrack when connection is closed should throw InvalidStateError; addTrack - Calling removeTrack when connection is closed should throw InvalidStateError; addTransceiver - Calling removeTrack on different connection that is closed should throw InvalidStateError; addTrack - Calling removeTrack on different connection that is closed should throw InvalidStateError; addTransceiver - Calling removeTrack on different connection should throw InvalidAccessError; addTrack - Calling removeTrack on different connection should throw InvalidAccessError; addTransceiver - Calling removeTrack with valid sender should set sender.track to null; addTrack - Calling removeTrack with valid sender should set sender.track to null; Calling removeTrack with currentDirection sendrecv should set direction to recvonly; Calling removeTrack with currentDirection sendonly should set direction to inactive; Calling removeTrack with currentDirection recvonly should not change direction; Calling removeTrack with currentDirection inactive should not change direction; Calling removeTrack on a stopped transceiver should be a no-op; Calling removeTrack on a null track should have no effect.

### `RTCPeerConnection-setDescription-transceiver.html`, 6 cases

| Case | Ours |
|---|---|
| setRemoteDescription should set transceiver inactive if its corresponding m section is rejected (sending ends) | `UpstreamMediaTests.anAnswerTurnsDownMedia` |

- **Only about JavaScript's or C++'s own objects** (2): setLocalDescription(offer) with m= section should assign mid to corresponding transceiver; setRemoteDescription(offer) with m= section and no existing transceiver should create corresponding transceiver.
- **Rolls back, which the library does with an offer of the other side's that the web view can't answer; the page test 'the microphone moves to the line the other side listens in now, and back if that offer is refused' has what matters of it** (3): setLocalDescription(rollback) should unset transceiver.mid; setLocalDescription(rollback) should only unset transceiver mids associated with current round; setRemoteDescription(rollback) should remove newly created transceiver from transceiver list.

### `RTCPeerConnection-setRemoteDescription-nomsid.html`, 1 case

| Case | Ours |
|---|---|
| setRemoteDescription with an SDP without a=msid lines triggers ontrack with a default stream. | `UpstreamMediaTests.offersCanLeaveOutWhoseItIs` |

### `RTCPeerConnection-setRemoteDescription-replaceTrack.https.html`, 6 cases

- **Only about JavaScript's or C++'s own objects** (6): replaceTrack() sets the track attribute to a new track; replaceTrack() sets the track attribute to null; replaceTrack() does not set the track synchronously; replaceTrack() rejects when the peer connection is closed; replaceTrack() does not reject when invoked after removeTrack(); replaceTrack() does not reject after a subsequent removeTrack().

### `RTCPeerConnection-setRemoteDescription-simulcast.https.html`, 1 case

| Case | Ours |
|---|---|
| createAnswer() attaches to an existing transceiver with a remote simulcast offer (the same) | `UpstreamMediaTests.aServerMayWantSeveralSizes` |

### `RTCPeerConnection-setRemoteDescription-tracks.https.html`, 14 cases

| Case | Ours |
|---|---|
| addTrack() with a track and no stream makes ontrack fire with a track and no stream. | `UpstreamMediaTests.offersCanLeaveOutWhoseItIs` |
| addTrack() with a track and a stream makes ontrack fire with a track and a stream. | `UpstreamMediaTests.offersCanLeaveOutWhoseItIs` |
| ontrack fires before setRemoteDescription resolves. (before `acceptOffer` returns) | page: "several voices play"<br>`UpstreamMediaTests.aCallGoesBothWays` |
| addTrack() with two tracks and one stream makes ontrack fire twice with the tracks and shared stream. | `UpstreamMediaTests.twoVideosAreToldApart` |
| addTrack() for an existing stream makes stream.onaddtrack fire. | `UpstreamMediaTests.linesCanComeLittleByLittle` |
| stream.onaddtrack fires before setRemoteDescription resolves. | `UpstreamMediaTests.linesCanComeLittleByLittle` |
| addTrack() with a track and two streams makes ontrack fire with a track and two streams. (we give the first) | page: "a track of two streams has the id of the first" |
| removeTrack() makes stream.onremovetrack fire and the track to be removed from the stream. | `UpstreamMediaTests.mediaEndsAndComesBack` |
| stream.onremovetrack fires before setRemoteDescription resolves. | `UpstreamMediaTests.mediaEndsAndComesBack` |
| removeTrack() makes track.onmute fire and the track to be muted. (the track is gone) | `UpstreamMediaTests.offersTurnMediaAround` |
| track.onmute fires before setRemoteDescription resolves. (the same) | `UpstreamMediaTests.offersTurnMediaAround` |

- **Only about JavaScript's or C++'s own objects** (3): ontrack's receiver matches getReceivers(); removeTrack() does not remove the receiver; removeTrack() twice is safe.

### `RTCPeerConnection-transceivers.https.html`, 44 cases

| Case | Ours |
|---|---|
| setRemoteDescription(offer): ontrack fires with a track | `UpstreamMediaTests.aCallGoesBothWays` |
| setRemoteDescription(offer): ontrack's stream.id is the same as stream.id | `GroupTests.followsWhoComesAndGoes` |
| setRemoteDescription(offer): transceiver.mid is the same on both ends | page: "several voices play" |
| setLocalDescription(answer): transceiver.currentDirection is recvonly | `UpstreamMediaTests.answersHaveWhatBothWant` |
| setLocalDescription(answer): transceiver.currentDirection is sendonly | `UpstreamMediaTests.turnsDownWhatTheAppDoesNotWant` |
| addTransceiver(0 streams): ontrack fires with no stream | `UpstreamMediaTests.offersCanLeaveOutWhoseItIs` |
| addTransceiver(1 stream): ontrack fires with corresponding stream | `GroupTests.followsWhoComesAndGoes` |
| addTransceiver(2 streams): ontrack fires with corresponding two streams (we give the first) | page: "a track of two streams has the id of the first" |
| addTrack(0 streams): ontrack fires with no stream | `UpstreamMediaTests.offersCanLeaveOutWhoseItIs` |
| addTrack(1 stream): ontrack fires with corresponding stream | `GroupTests.followsWhoComesAndGoes` |
| addTrack(2 streams): ontrack fires with corresponding two streams (we give the first) | page: "a track of two streams has the id of the first" |
| Can setup two-way call using a single transceiver | `UpstreamMediaTests.aCallGoesBothWays` |
| Closing the PC stops the transceivers | `UpstreamMediaTests.closesWhileFramesCome` |
| Changing transceiver direction to 'sendrecv' makes ontrack fire | page: "a track comes once its line sends, and stays the same while that goes on"<br>`UpstreamMediaTests.offersTurnMediaAround` |

- **Only about JavaScript's or C++'s own objects** (30): addTrack: creates a transceiver for the sender; addTrack: "transceiver == {sender,receiver}"; addTrack: transceiver.sender is associated with the track; addTrack: transceiver.receiver has its own track; addTrack: transceiver.receiver's track is muted; addTrack: transceiver is not associated with an m-section; addTrack: transceiver is not stopped; addTrack: transceiver's direction is sendrecv; addTrack: transceiver's currentDirection is null; setLocalDescription(offer): transceiver gets associated with an m-section; setLocalDescription(offer): transceiver.mid matches the offer SDP; setRemoteDescription(offer): ontrack fires with a transceiver; setRemoteDescription(offer): "transceiver == {sender,receiver}"; setRemoteDescription(offer): transceiver.direction is recvonly; setRemoteDescription(offer): transceiver.currentDirection is null; setRemoteDescription(offer): transceiver.stopped is false; addTransceiver(track): creates a transceiver for the track; addTransceiver(track): "transceiver == {sender,receiver}"; addTransceiver(track, init): initialize direction to inactive; addTransceiver(track, init): initialize sendEncodings[0].active to false; addTransceiver('audio'): creates a transceiver with direction sendrecv; addTransceiver('audio'): transceiver.receiver.track.kind == 'audio'; addTransceiver('video'): transceiver.receiver.track.kind == 'video'; addTransceiver('audio'): transceiver.sender.track == null; addTransceiver('audio'): transceiver.currentDirection is null; addTransceiver('audio'): transceiver.stopped is false; addTrack reuses reusable transceivers; addTransceiver does not reuse reusable transceivers; transceiver.sender.track does not revert to an old state; transceiver.direction does not revert to an old state.

### `RTCPeerConnection-video-element-loadedmetadata-event.html`, 1 case

| Case | Ours |
|---|---|
| the size is there with loadedmetadata | `UpstreamMediaTests.aCallGoesBothWays` |

### `RTCPeerConnection-videoDetectorTest.html`, 1 case

- **Tests a helper of the tests there** (1): Signal detector detects track change within reasonable time.

### `RTCRtpEncodingParameters-codec-opus-stereo.https.html`, 2 cases

- **The API has nothing like it** (2): Sending and receiving a mono track with opus (stereo decoder upmix); Sending and receiving a stereo track with opus.

### `RTCRtpParameters-codec.html`, 22 cases

- **The API has nothing like it** (22): Codec should be undefined by default on audio encodings; Codec should be undefined by default on video encodings; Creating an audio sender with addTransceiver and codec should work; Creating a video sender with addTransceiver and codec should work; Setting codec on an audio sender with setParameters should work; Setting codec on a video sender with setParameters should work; Creating an audio sender with addTransceiver and non-existing codec should throw OperationError; Creating an audio sender with addTransceiver and non-existing codec type should throw OperationError; Creating a video sender with addTransceiver and non-existing codec should throw OperationError; Creating a video sender with addTransceiver and non-existing codec type should throw OperationError; Setting a non-existing codec on an audio sender with setParameters should throw InvalidModificationError; Setting a non-existing codec on a video sender with setParameters should throw InvalidModificationError; Setting a non-preferred codec on an audio sender with setParameters should throw InvalidModificationError; Setting a non-preferred codec on a video sender with setParameters should throw InvalidModificationError; Setting a non-negotiated codec on an audio sender with setParameters should throw InvalidModificationError; Setting a non-negotiated codec on a video sender with setParameters should throw InvalidModificationError; Codec should be undefined after negotiating away the currently set codec on an audio sender; Codec should be undefined after negotiating away the currently set codec on a video sender; Stats output-rtp should match the selected codec in non-simulcast usecase on an audio sender; Stats output-rtp should match the selected codec in non-simulcast usecase on a video sender; Stats output-rtp should match the selected codec in simulcast usecase on a video sender; Stats output-rtp should match the selected mixed codecs in simulcast usecase on a video sender.

### `RTCRtpParameters-codecs.html`, 17 cases

- **The API has nothing like it** (17): setParameters() with codec.payloadType modified should reject with InvalidModificationError (${kind}); setParameters() with codec.mimeType modified should reject with InvalidModificationError (${kind}); setParameters() with codec.clockRate modified should reject with InvalidModificationError (${kind}); setParameters() with codec.channels modified should reject with InvalidModificationError (${kind}); setParameters() with codec.sdpFmtpLine modified should reject with InvalidModificationError (${kind}); setParameters() with new codecs inserted should reject with InvalidModificationError (${kind}); setParameters() with codecs removed should reject with InvalidModificationError (${kind}); setParameters() with codecs reordered should reject with InvalidModificationError (${kind}); setParameters() with codecs undefined should reject with InvalidModificationError (${kind}); RTCRtpSender.getParameters() should not have codecs before SDP negotiation completes (${kind}); RTCRtpReceiver.getParameters() should not have codecs before SDP negotiation completes (${kind}); RTCRtpSender.getParameters() should have codecs after negotiation (${kind}); RTCRtpReceiver.getParameters() should have codecs after negotiation (${kind}); RTCRtpReceiver.getParameters() codecs should match local SDP (${kind}, offerer); RTCRtpReceiver.getParameters() codecs should match local SDP (${kind}, answerer); RTCRtpSender.getParameters() codecs should match remote SDP (${test.description}, offerer); RTCRtpSender.getParameters() codecs should match remote SDP (${test.description}, answerer).

### `RTCRtpParameters-encodings.html`, 30 cases

- **The API has nothing like it** (30): getParameters should return RTCRtpEncodingParameters with all required fields; addTransceiver(audio) with undefined sendEncodings should have default encoding parameter with active set to true; addTransceiver(video) with undefined sendEncodings should have default encoding parameter with active set to true and scaleResolutionDownBy set to 1; addTransceiver(audio) with empty list sendEncodings should have default encoding parameter with active set to true; addTransceiver(video) with empty list sendEncodings should have default encoding parameter with active set to true and scaleResolutionDownBy set to 1; addTransceiver(video) should auto-set scaleResolutionDownBy to 1 when some encodings have it, but not all; addTransceiver should auto-set scaleResolutionDownBy to powers of 2 (descending) when absent; addTransceiver with a ridiculous number of encodings should truncate the list; addTransceiver(audio) with multiple encodings should result in one encoding with no properties other than active; addTransceiver(audio) should remove valid scaleResolutionDownBy; addTransceiver(audio) should remove invalid scaleResolutionDownBy; setParameters with scaleResolutionDownBy on an audio sender should succeed, but remove the scaleResolutionDownBy; setParameters with an invalid scaleResolutionDownBy on an audio sender should succeed, but remove the scaleResolutionDownBy; addTransceiver with duplicate rid and multiple encodings throws TypeError; addTransceiver with missing rid and multiple encodings throws TypeError; addTransceiver with empty rid throws TypeError; addTransceiver with invalid rid characters throws TypeError; addTransceiver with rid longer than 255 characters throws TypeError; addTransceiver with scaleResolutionDownBy < 1 throws RangeError; sender.getParameters() should return sendEncodings set by addTransceiver(); sender.setParameters() with added encodings should reject with InvalidModificationError; sender.setParameters() with removed encodings should reject with InvalidModificationError; sender.setParameters() with reordered encodings should reject with InvalidModificationError; sender.setParameters() with encodings unset should reject with TypeError; sender.setParameters() with empty encodings should reject with InvalidModificationError (video); sender.setParameters() with empty encodings should reject with InvalidModificationError (audio); setParameters() with modified encoding.rid field should reject with InvalidModificationError; setParameters() with encoding.scaleResolutionDownBy field set to less than 1.0 should reject with RangeError; setParameters() with missing encoding.scaleResolutionDownBy field should succeed, and set the value back to 1; setParameters() with encoding.scaleResolutionDownBy field set to greater than 1.0 should succeed.

### `RTCRtpParameters-headerExtensions.html`, 1 case

- **The API has nothing like it** (1): setParameters() with modified headerExtensions should reject with InvalidModificationError.

### `RTCRtpParameters-maxFramerate.html`, 5 cases

- **The API has nothing like it** (5): addTransceiver() with sendEncoding.maxFramerate field set to less than 0 should reject with RangeError; addTransceiver('audio') with sendEncoding.maxFramerate should succeed, but remove the maxFramerate, even if it is invalid; setParameters with maxFramerate on an audio sender should succeed, but remove the maxFramerate; setParameters with an invalid maxFramerate on an audio sender should succeed, but remove the maxFramerate; setParameters() with encoding.maxFramerate field set to less than 0 should reject with RangeError.

### `RTCRtpParameters-rtcp.html`, 2 cases

- **The API has nothing like it** (2): setParameters() with modified rtcp.cname should reject with InvalidModificationError; setParameters() with modified rtcp.reducedSize should reject with InvalidModificationError.

### `RTCRtpParameters-transactionId.html`, 8 cases

- **The API has nothing like it** (8): sender.getParameters() should return the same transaction ID if called back-to-back without relinquishing the event loop, even if the microtask queue runs; sender.getParameters() should return the same transaction ID if called back-to-back without relinquishing the event loop, even if there is an intervening call to setParameters; sender.getParameters() should return a different transaction ID if the event loop is relinquished between multiple calls; sender.setParameters() with transaction ID different from last getParameters() should reject with InvalidModificationError; sender.setParameters() with transaction ID unset should reject with TypeError; setParameters() twice with the same parameters should reject with InvalidStateError; setParameters() with parameters older than last getParameters() should reject with InvalidModificationError; setParameters() when the event loop has been relinquished since the last getParameters() should reject with InvalidStateError.

### `RTCRtpReceiver-audio-jitterBufferTarget-stats.https.html`, 1 case

- **The API has nothing like it** (1): measure raising and lowering audio jitterBufferTarget.

### `RTCRtpReceiver-getCapabilities.html`, 3 cases

- **The API has nothing like it** (3): RTCRtpSender.getCapabilities('audio') should return RTCRtpCapabilities dictionary; RTCRtpSender.getCapabilities('video') should return RTCRtpCapabilities dictionary; RTCRtpSender.getCapabilities('dummy') should return null.

### `RTCRtpReceiver-getContributingSources.https.html`, 2 cases

- **The API has nothing like it** (2): [audio] getContributingSources() returns an empty list in loopback call; [video] getContributingSources() returns an empty list in loopback call.

### `RTCRtpReceiver-getParameters.html`, 4 cases

- **The API has nothing like it** (4): getParameters() with audio receiver; getParameters() with video receiver; getParameters() with simulcast video receiver; getParameters() surfaces codecs on two-way receiver at the right time.

### `RTCRtpReceiver-getStats.https.html`, 5 cases

- **Only about JavaScript's or C++'s own objects** (5): receiver.getStats() via addTransceiver should return stats report containing inbound-rtp stats; receiver.getStats() via addTrack should return stats report containing inbound-rtp stats; receiver.getStats() should work on a stopped transceiver but not have inbound-rtp objects after renegotiation; receiver.getStats() should work with a closed PeerConnection but not have inbound-rtp objects; receiver.getStats() should return stats report containing ICE candidate stats.

### `RTCRtpReceiver-getSynchronizationSources.https.html`, 7 cases

- **The API has nothing like it** (7): getSynchronizationSources(), case 1; getSynchronizationSources(), case 2; getSynchronizationSources(), case 3; getSynchronizationSources(), case 4; getSynchronizationSources(), case 5; getSynchronizationSources(), case 6; getSynchronizationSources(), case 7.

### `RTCRtpReceiver-jitterBufferTarget.html`, 12 cases

- **The API has nothing like it** (12): audio jitterBufferTarget is null by default; audio jitterBufferTarget accepts posititve values; audio jitterBufferTarget accepts values up to 4000 milliseconds; audio jitterBufferTarget returns last valid value on throw; audio jitterBufferTarget allows zero value; audio jitterBufferTarget allows to reset value to null; video jitterBufferTarget is null by default; video jitterBufferTarget accepts posititve values; video jitterBufferTarget accepts values up to 4000 milliseconds; video jitterBufferTarget returns last valid value; video jitterBufferTarget allows zero value; video jitterBufferTarget allows to reset value to null.

### `RTCRtpReceiver-track-settings.tentative.html`, 1 case

- **The API has nothing like it** (1): RTCRtpReceiver.track.getSettings() contains resolution entries.

### `RTCRtpReceiver-video-anyCodec.html`, 1 case

- **Inside libwebrtc: codecs, RTP and DTLS** (1): An RTCRtpReceiver is prepared to receive any negotiated codec.

### `RTCRtpReceiver-video-jitterBufferTarget-stats.html`, 1 case

- **The API has nothing like it** (1): measure raising and lowering video jitterBufferTarget.

### `RTCRtpReceiver.https.html`, 8 cases

- **Only about JavaScript's or C++'s own objects** (8): RTCRtpReceiver should have a null transport initially; RTCRtpReceiver should have a transport after sLD(offer); RTCRtpReceiver should have a null transport after rollback of sLD(offer); RTCRtpReceiver should have a null transport after sRD(offer); RTCRtpReceiver should have the same transport object as its corresponding RTCRtpSender; RTCRtpReceivers that share a bundle transport should have the same transport object; RTCRtpReceivers that do not necessarily share a bundle transport should not have the same transport object; RTCRtpReceiver should have the same transport object after an ICE restart.

### `RTCRtpSender-encode-same-track-twice.https.html`, 1 case

- **The API has nothing like it** (1): Two RTCRtpSenders encoding the same track.

### `RTCRtpSender-getCapabilities.html`, 3 cases

- **The API has nothing like it** (3): RTCRtpSender.getCapabilities('audio') should return RTCRtpCapabilities dictionary; RTCRtpSender.getCapabilities('video') should return RTCRtpCapabilities dictionary; RTCRtpSender.getCapabilities('dummy') should return null.

### `RTCRtpSender-getParameters.html`, 1 case

- **The API has nothing like it** (1): getParameters() surfaces codecs on two-way sender with addTrack at the right time.

### `RTCRtpSender-getStats.https.html`, 5 cases

- **Only about JavaScript's or C++'s own objects** (5): sender.getStats() via addTransceiver should return stats report containing outbound-rtp stats; sender.getStats() via addTrack should return stats report containing outbound-rtp stats; sender.getStats() should work on a stopped transceiver but not have outbound-rtp stats after renegotiation; sender.getStats() should work with a closed PeerConnection but not have outbound-rtp objects; sender.getStats() should return stats report containing ICE candidate stats.

### `RTCRtpSender-maxFramerate.https.html`, 2 cases

- **The API has nothing like it** (2): setParameters() with maxFramerate limits the encoded frame rate of a canvas track generated at 60 fps; setParameters() with maxFramerate limits the encoded frame rate of a VideoTrackGenerator track generated at 60 fps.

### `RTCRtpSender-replaceTrack.https.html`, 12 cases

| Case | Ours |
|---|---|
| ReplaceTrack transmits the new track not the old track | `SendPicturesTests.givesWayToTheCameraAndTakesItBack`<br>`SendSoundTests.endsWithTheConnection` |
| ReplaceTrack null -> new track transmits the new track | `SendPicturesTests.sendsPicturesOfAnySize`<br>`SendAudioTests.sendsTheMicrophone` |

- **Only about JavaScript's or C++'s own objects** (10): Calling replaceTrack on closed connection should reject with InvalidStateError; Calling replaceTrack with track of different kind should reject with TypeError; Calling replaceTrack on stopped sender should reject with InvalidStateError; Calling replaceTrack on sender with null track and not set to session description should resolve with sender.track set to given track; Calling replaceTrack on sender not set to session description should resolve with sender.track set to given track; Calling replaceTrack(null) on sender not set to session description should resolve with sender.track set to null; Calling replaceTrack(null) on sender set to session description should resolve with sender.track set to null; Calling replaceTrack on sender with stopped track and and set to session description should resolve with sender.track set to given track; Calling replaceTrack on sender with similar track and and set to session description should resolve with sender.track set to new track; replaceTrack(null) followed synchronously by addTrack() does not reuse the sender.

### `RTCRtpSender-setParameters.html`, 3 cases

- **The API has nothing like it** (3): setParameters() when transceiver is stopped should reject with InvalidStateError; setParameters() with already used parameters should work if the event loop has not been relinquished; setParameters() with already used parameters should reject with InvalidStateError if the event loop has been relinquished.

### `RTCRtpSender-setStreams.https.html`, 5 cases

| Case | Ours |
|---|---|
| setStreams causes streams to be reported via ontrack on callee | `SendSoundTests.goesWithPictures` |

- **Only about JavaScript's or C++'s own objects** (4): setStreams can be used to reconstruct a stream with a track on the remote side; Adding streams and changing direction causes new streams to be reported via ontrack on callee; Adding streams to an active transceiver causes new streams to be reported via ontrack on callee; setStreams() fires InvalidStateError on a closed peer connection.

### `RTCRtpSender-transport.https.html`, 4 cases

- **Only about JavaScript's or C++'s own objects** (4): RTCRtpSender.transport is null when unconnected; RTCRtpSender/receiver.transport has a value when connected; sender/receiver.transport at the right time, with each bundle policy; sender/receiver/SCTP transport at the right time, with each bundle policy.

### `RTCRtpSender.https.html`, 9 cases

- **Only about JavaScript's or C++'s own objects** (9): Video sender @dtmf is null; RTCRtpSender should have a null transport initially; RTCRtpSender should have a transport after sLD(offer); RTCRtpSender should have a null transport after rollback of sLD(offer); RTCRtpSender should have a null transport after sRD(offer); RTCRtpSender should have the same transport object as its corresponding RTCRtpReceiver; RTCRtpSenders that share a bundle transport should have the same transport object; RTCRtpSenders that do not necessarily share a bundle transport should not have the same transport object; RTCRtpSender should have the same transport object after an ICE restart.

### `RTCRtpTransceiver-direction.html`, 3 cases

- **Only about JavaScript's or C++'s own objects** (3): setting direction should change transceiver.direction; setting direction with same direction should have no effect; setting direction should change transceiver.direction independent of transceiver.currentDirection.

### `RTCRtpTransceiver-setCodecPreferences.html`, 21 cases

- **An app chooses no codecs; `VideoViewTest.leavesOutH265` has what the library does with them** (21): setCodecPreferences() on audio transceiver with codecs returned from RTCRtpReceiver.getCapabilities('audio') should succeed; setCodecPreferences() on video transceiver with codecs returned from RTCRtpReceiver.getCapabilities('video') should succeed; setCodecPreferences([]) should succeed; setCodecPreferences() with reordered codecs should succeed; setCodecPreferences() with only VP8 should succeed; setCodecPreferences() with only H264 should succeed; setCodecPreferences() should allow setting H264 as first codec; setCodecPreferences() should allow setting VP8 as first codec; setCodecPreferences() on audio transceiver with codecs returned from getCapabilities('video') should throw InvalidModificationError; setCodecPreferences() with user defined codec with invalid mimeType should throw InvalidModificationError; setCodecPreferences() with user defined codec should throw InvalidModificationError; setCodecPreferences() with user defined codec together with codecs returned from getCapabilities() should throw InvalidModificationError; setCodecPreferences() with modified codec clock rate should throw InvalidModificationError; setCodecPreferences() with modified codec channel count should throw InvalidModificationError; setCodecPreferences() with modified codec parameters should throw InvalidModificationError; setCodecPreferences() with modified codecs returned from getCapabilities() should throw InvalidModificationError; setCodecPreferences() modifies the order of audio codecs in createOffer; setCodecPreferences() modifies the order of video codecs in createOffer; setCodecPreferences() can remove ${resiliencyMechanism}; setCodecPreferences() filters on receiver and prefers receiver order; setCodecPreferences should accept ${kind} codecs regardless of mimeType case.

### `RTCRtpTransceiver-stop.html`, 9 cases

| Case | Ours |
|---|---|
| If a transceiver is stopped remotely, setting a locally generated answer should still work | `UpstreamMediaTests.mediaEndsAndComesBack`<br>`UpstreamMediaTests.theFirstLineCanEnd` |

- **Only about JavaScript's or C++'s own objects** (8): A transceiver added and stopped before the initial offer generation should not trigger an offer m-section generation; A transceiver added and stopped should not crash when getting receiver's transport; During renegotiation, adding and stopping a transceiver should not trigger a renegotiated offer m-section generation; A stopped sendonly transceiver should generate an inactive m-section in the offer; A stopped inactive transceiver should generate an inactive m-section in the offer; If a transceiver is stopped locally, setting a locally generated answer should still work; If a transceiver is stopped, transceivers, senders and receivers should disappear after offer/answer; If a transceiver is stopped, transceivers should end up in state stopped.

### `RTCRtpTransceiver-stopping.https.html`, 8 cases

| Case | Ours |
|---|---|
| [${kind}] Remotely stopping a transceiver ends the track | `UpstreamMediaTests.mediaEndsAndComesBack` |
| [${kind}] Rollback when transceiver is not removed does not end track | `UpstreamMediaTests.mediaFlowsWhenBothOfferAtOnce` |
| [${kind}] Glare when transceiver is not removed does not end track | `UpstreamMediaTests.mediaFlowsWhenBothOfferAtOnce` |

- **Only about JavaScript's or C++'s own objects** (5): [${kind}] Locally stopped transceiver goes from stopping to stopped; [${kind}] Locally stopping a transceiver ends the track; [${kind}] Remotely stopped transceiver goes directly to stopped; [${kind}] Rollback when removing transceiver does end the track; [${kind}] Rollback when removing transceiver makes it stopped.

### `RTCRtpTransceiver.https.html`, 41 cases

| Case | Ours |
|---|---|
| checkNoMidOffer | `UpstreamMediaTests.linesCanHaveNoNames` |
| checkNoMidAnswer | `UpstreamMediaTests.linesCanHaveNoNames` |
| checkSendrecvWithNoSendTrack (a side that could send and does not) | `UpstreamMediaTests.offersTurnMediaAround` |
| checkMsectionReuse | `UpstreamMediaTests.mediaEndsAndComesBack` |
| checkBundleTagRejected (**a find**) | `UpstreamMediaTests.theFirstLineCanEnd` |
| track with ${kind} is muted after SRD (`size` is null) | `GroupTests.followsWhoComesAndGoes` |
| track with ${kind} gets unmuted when packets flow. | `UpstreamMediaTests.aCallGoesBothWays` |
| track with ${kind} stays muted when setting the transceiver direction to 'sendrecv' after 'inactive' but no packets flow (`size` stays null) | `GroupTests.followsWhoComesAndGoes` |
| track with ${kind} gets muted when setting the transceiver direction to 'inactive' | `UpstreamMediaTests.offersTurnMediaAround` |
| track with ${kind} gets unmuted when setting the transceiver direction to 'sendrecv' after 'inactive' | `UpstreamMediaTests.offersTurnMediaAround` |

- **Only about JavaScript's or C++'s own objects** (31): checkAddTransceiverNoTrack; checkAddTransceiverWithTrack; checkAddTransceiverWithAddTrack; checkAddTransceiverWithDirection; checkAddTransceiverWithSetRemoteOfferSending; checkAddTransceiverWithSetRemoteOfferNoSend; checkAddTransceiverBadKind; checkSetDirection; checkSendrecvWithTracklessStream; checkAddTransceiverNoTrackDoesntPair; checkAddTransceiverWithTrackDoesntPair; checkAddTransceiverThenReplaceTrackDoesntPair; checkAddTransceiverThenAddTrackPairs; checkAddTrackPairs; checkReplaceTrackNullDoesntPreventPairing; checkRemoveAndReadd; checkAddTrackExistingTransceiverThenRemove; checkRemoveTrackNegotiation; checkStopAfterClose; checkRollbackAndSetRemoteOfferWithDifferentType; checkStopAfterCreateOfferWithReusedMsection; checkAddIceCandidateToStoppedTransceiver; checkCurrentDirection; checkLocalRollback; checkRemoteRollback; checkStop; checkStopAfterCreateAnswer; checkStopAfterCreateOffer; checkStopAfterSetLocalAnswer; checkStopAfterSetLocalOffer; checkStopAfterSetRemoteOffer.

### `RTCTrackEvent-constructor.html`, 7 cases

- **Only about JavaScript's or C++'s own objects** (7): new RTCTrackEvent() with valid receiver, track, transceiver should succeed; new RTCTrackEvent() with valid receiver, track, streams, transceiver should succeed; new RTCTrackEvent() with valid receiver, track, multiple streams, transceiver should succeed; new RTCTrackEvent() with unrelated receiver, track, streams, transceiver should succeed; new RTCTrackEvent() with no transceiver should throw TypeError; new RTCTrackEvent() with no track should throw TypeError; new RTCTrackEvent() with no receiver should throw TypeError.

### `RTCTrackEvent-fire.html`, 9 cases

| Case | Ours |
|---|---|
| a=msid:- should result in a track event with no streams | `UpstreamMediaTests.offersCanLeaveOutWhoseItIs` |
| Applying a remote description with a new msid should trigger firing an event with populated streams | page: "a track whose stream only gets a name later is a new one" |

- **Descriptions that say it twice, in old and new ways, or take it back** (7): When a=msid is absent, the track should still be associated with a stream; Source-level msid should be ignored if media-level msid is present; Source-level msid should be parsed if media-level msid is absent; Source-level msid should be ignored, or an error should be thrown, if a different media-level msid is present; stream ids should be found even if msid-semantic is absent; Duplicate a=msid should result in a track event with one stream; Applying a remote description with removed msid should trigger firing a removetrack event on the corresponding stream.

### `no-media-call.html`, 1 case

- **The connection itself, ICE, TURN and channels, not media** (1): a call without media.

### `outbound-rtp-encoding-index.https.html`, 3 cases

- **The API has nothing like it** (3): In singlecast, encodingIndex is 0; In simulcast, encodingIndex reflects index of sendEncodings; encodingIndex is undefined for audio streams.

### `promises-call.html`, 1 case

- **Only data, which every test of a channel here has** (1): Can set up a basic WebRTC call with only data using promises.

### `receiver-track-live.https.html`, 4 cases

| Case | Ours |
|---|---|
| Setup audio call | `UpstreamMediaTests.aCallGoesBothWays` |
| Inactivate the audio transceiver | `UpstreamMediaTests.offersTurnMediaAround` |
| Reactivate the audio transceiver | `UpstreamMediaTests.offersTurnMediaAround` |

- **Only tidies up** (1): Clean-up.

### `recvonly-transceiver-can-become-sendrecv.https.html`, 2 cases

| Case | Ours |
|---|---|
| [audio] recvonly transceiver can become sendrecv | `UpstreamMediaTests.offersTurnMediaAround` |
| [video] recvonly transceiver can become sendrecv | `UpstreamMediaTests.offersTurnMediaAround` |

### `rtp-stats-lifetime.https.html`, 7 cases

- **The API has nothing like it** (7): RTCOutboundRtpStreamStats does not exist as early as have-local-offer; RTCOutboundRtpStreamStats exists after returning to stable; RTCOutboundRtpStreamStats exists per simulcast encoding; RTCInboundRtpStreamStats are created by packet reception; RTCOutboundRtpStreamStats exist in ${name}.getStats() after created with a null track through pc.addTransceiver("${kind}"); RTCOutboundRtpStreamStats remain in ${name}.getStats() after sender.replaceTrack(null); RTCInboundRtpStreamStats exists for early media.

### `simplecall-no-ssrcs.https.html`, 1 case

| Case | Ours |
|---|---|
| Can set up a basic WebRTC call without announcing ssrcs. | `UpstreamMediaTests.offersCanLeaveOutWhoseItIs` |

### `simplecall.https.html`, 1 case

| Case | Ours |
|---|---|
| Can set up a basic WebRTC call. | `UpstreamMediaTests.aCallGoesBothWays` |

### `protocol/RTCPeerConnection-payloadTypes.html`, 1 case

- **Inside libwebrtc: codecs, RTP and DTLS** (1): createOffer with the maximum set of codecs does not generate invalid payload types.

### `protocol/additional-codecs.html`, 1 case

- **Inside libwebrtc: codecs, RTP and DTLS** (1): Listing an additional codec in the answer causes it to be sent.

### `protocol/av1-profile-asymmetry.https.html`, 1 case

- **Inside libwebrtc: codecs, RTP and DTLS** (1): setParameters() ignores the asymmetrical AV1 parameter 'profile'.

### `protocol/codecs-filtered-by-direction.https.html`, 2 cases

- **Inside libwebrtc: codecs, RTP and DTLS** (2): Codecs get filtered by direction for sendonly; Codecs get filtered by direction for recvonly.

### `protocol/codecs-subsequent-offer.https.html`, 1 case

- **Inside libwebrtc: codecs, RTP and DTLS** (1): A subsequent offer after a VP8-only negotiation includes at least all mandatory to implement codecs.

### `protocol/direction.html`, 2 cases

- **Only about JavaScript's or C++'s own objects** (2): Rejects invalid modification of send direction; Rejects invalid modification of receive direction.

### `protocol/h264-fmtp-modifies-level.https.html`, 3 cases

- **Inside libwebrtc: codecs, RTP and DTLS** (3): Level 2.0 alone limits the sent video to level 2.0; Level 2.0 with max-fs/max-mbps raised allows level 3.1 sized video; Level 3.1 with max-fs/max-mbps lowered limits video to level 2.0 sizes.

### `protocol/h264-profile-levels.https.html`, 1 case

- **Inside libwebrtc: codecs, RTP and DTLS** (1):  H264 video is appropriately constrained.

### `protocol/h264-unidirectional-codec-offer.https.html`, 3 cases

- **Inside libwebrtc: codecs, RTP and DTLS** (3): Offer to receive a recvonly H264 codec on a recvonly transceiver; Offering a recvonly codec on a sendrecv transceiver; Offer to send a sendonly H264 codec on a sendonly transceiver.

### `protocol/h265-level-id.https.html`, 3 cases

- **Inside libwebrtc: codecs, RTP and DTLS** (3): Offer to send H265, answer to receive level-id=30 results in level-id=30; Offer to receive level-id=30 and set codec from getParameters; Offer to receive level-id=30 and set codec from getCapabilities.

### `protocol/h265-loopback.https.html`, 1 case

- **Inside libwebrtc: codecs, RTP and DTLS** (1): Negotiate H265 loopback and verify frames are flowing.

### `protocol/handover-media.html`, 2 cases

| Case | Ours |
|---|---|
| ICE restart | `UpstreamMediaTests.mediaFlowsThroughIceRestarts` |

- **Another connection takes the other side's place, which the library refuses: `page: what is out of date or of another connection is refused`** (1): handover with multiple transports.

### `protocol/jsep-initial-offer.https.html`, 1 case

- **What a web view writes into its own descriptions, which the library sends on as it is** (1): Offer conforms to basic SDP requirements.

### `protocol/msid-generate.html`, 12 cases

- **What a web view writes into its own descriptions, which the library sends on as it is** (12): No media track produces no MSID; AddTrack without a stream produces MSID with no stream ID; AddTrack with a stream produces MSID with a stream ID; AddTrack with two streams produces two MSID lines; AddTrack with the stream twice produces single MSID with a stream ID; AddTransceiver without a stream produces MSID with no stream ID; AddTransceiver with a stream produces MSID with a stream ID; AddTransceiver with two streams produces two MSID lines; AddTransceiver with the stream twice produces single MSID with a stream ID; SetStreams with a stream produces MSID with a stream ID; SetStreams with two streams produces two MSID lines; SetStreams with the stream twice produces single MSID with a stream ID.

### `protocol/msid-parse.html`, 5 cases

| Case | Ours |
|---|---|
| Description with msid:- appid produces a track with no stream | `UpstreamMediaTests.offersCanLeaveOutWhoseItIs` |
| Description with msid:foo bar produces a stream with id foo | `GroupTests.followsWhoComesAndGoes` |
| Description with two msid produces two streams (we give the first) | page: "a track of two streams has the id of the first" |

- **No name at all, and half of one, where web views differ** (2): Description with no msid produces a track with a stream; Description with msid foo but no track id is accepted.

### `protocol/rtp-clockrate.html`, 1 case

- **Inside libwebrtc: codecs, RTP and DTLS** (1): video rtp timestamps increase by approximately 90000 per second.

### `protocol/rtp-demuxing.html`, 2 cases

| Case | Ours |
|---|---|
| Can demux two video tracks with the same payload type on an unbundled connection | `UpstreamMediaTests.twoVideosAreToldApart` |

- **Inside libwebrtc: codecs, RTP and DTLS** (1): Can demux two video tracks with different payload types on a bundled connection.

### `protocol/rtp-extension-support.html`, 2 cases

- **Inside libwebrtc: codecs, RTP and DTLS** (2): RTP header extension ${extension} is present in offer; RTP header extension reassignment causes failure.

### `protocol/rtp-headerextensions.html`, 4 cases

- **Inside libwebrtc: codecs, RTP and DTLS** (4):  header extension is supported; Negotiates the subset of supported extensions offered; Supports header extensions with id=15; Supports two-byte header extensions.

### `protocol/rtp-payloadtypes.html`, 3 cases

- **Inside libwebrtc: codecs, RTP and DTLS** (3): setRemoteDescription with a codec in the range 96-127 works; setRemoteDescription with a codec in the range 35-63 works; setRemoteDescription with a codec in the range 64-95 throws an InvalidAccessError.

### `protocol/rtx-codecs.https.html`, 4 cases

- **Inside libwebrtc: codecs, RTP and DTLS** (4): Initial offer should have sensible RTX mappings; Self-negotiated answer should have sensible RTX parameters; A remote offer generates sensible RTX references in answer; A remote offer with duplicate codecs generates sensible RTX references in answer.

### `protocol/simulcast-answer.html`, 3 cases

- **Sending several sizes from this side, for which there is no API** (3): createAnswer() with multiple send encodings should create simulcast answer; Using the ~rid SDP syntax in a remote offer does not control the local encodings active flag; Disabling encodings locally does not change the SDP.

### `protocol/simulcast-offer.html`, 1 case

- **Sending several sizes from this side, for which there is no API** (1): createOffer() with multiple send encodings should create simulcast offer.

### `protocol/transceiver-direction-match.html`, 1 case

- **Only about JavaScript's or C++'s own objects** (1): sendrecv transceiver is matched to remote recvonly m-section when offer has sendonly before recvonly.

### `protocol/transceiver-mline-recycling.html`, 2 cases

| Case | Ours |
|---|---|
| Reuses m-lines in remote negotiation | `UpstreamMediaTests.mediaEndsAndComesBack` |

- **The library ends no lines** (1): Reuses m-lines in local negotiation.

### `protocol/video-codecs.https.html`, 3 cases

- **Inside libwebrtc: codecs, RTP and DTLS** (3): H.264 and VP8 should be supported in initial offer; H.264 and VP8 should be negotiated after handshake; All H.264 codecs MUST include profile-level-id.

### `protocol/vp8-fmtp.html`, 1 case

- **Inside libwebrtc: codecs, RTP and DTLS** (1): setRemoteDescription parses max-fr and max-fs fmtp parameters.

### `simulcast/av1.https.html`, 1 case

- **Sending several sizes from this side, for which there is no API** (1): AV1 simulcast setup with two streams.

### `simulcast/basic.https.html`, 1 case

- **Sending several sizes from this side, for which there is no API** (1): Basic simulcast setup with two spatial layers.

### `simulcast/getStats.https.html`, 1 case

- **Sending several sizes from this side, for which there is no API** (1): Simulcast getStats results.

### `simulcast/h264.https.html`, 1 case

- **Sending several sizes from this side, for which there is no API** (1): H264 simulcast setup with two streams.

### `simulcast/negotiation-encodings.https.html`, 20 cases

- **Sending several sizes from this side, for which there is no API** (20): addTrack, then sRD(simulcast recv offer) results in simulcast; simulcast is not supported for audio; sRD(recv simulcast answer) can narrow the simulcast envelope specified by addTransceiver; sRD(recv simulcast answer) can narrow the simulcast envelope from a previous negotiation; sRD(simulcast offer) can narrow the simulcast envelope from a previous negotiation; Duplicate rids in sRD(offer) are ignored; Choices in rids in sRD(offer) are ignored; addTrack, then rollback of sRD(simulcast offer), brings us back to having a single encoding without a rid; sRD(simulcast offer), addTrack, then rollback brings us back to having a single encoding; Reordering of rids in sRD(answer) is ignored; Reordering of rids in sRD(reanswer) is ignored; Reordering of rids in sRD(reoffer) is ignored; Rollback of sRD(reoffer) with a single rid results in all previous encodings; sRD(recv simulcast answer) can narrow the simulcast envelope specified by addTransceiver by removing the first encoding; sRD(recv simulcast answer) can narrow the simulcast envelope from a previous negotiation by removing the first encoding; sRD(simulcast offer) can narrow the simulcast envelope from a previous negotiation by removing the first encoding; sender renegotiation to inactive does not disable simulcast; sender renegotiation to recvonly does not disable simulcast; receiver renegotiation to inactive does not disable simulcast; receiver renegotiation to sendonly does not disable simulcast.

### `simulcast/rid-manipulation.html`, 1 case

- **Sending several sizes from this side, for which there is no API** (1): Remote reanswer altering rids does not throw an exception.

### `simulcast/screenshare.https.html`, 1 case

- **Sending several sizes from this side, for which there is no API** (1): Basic simulcast setup with two spatial layers.

### `simulcast/setParameters-active.https.html`, 3 cases

- **Sending several sizes from this side, for which there is no API** (3): Simulcast setParameters active=false on first encoding stops sending frames for that encoding; Simulcast setParameters active=false on second encoding stops sending frames for that encoding; Simulcast setParameters active=false stops sending frames.

### `simulcast/setParameters-encodings.https.html`, 15 cases

- **Sending several sizes from this side, for which there is no API** (15): sRD(simulcast answer) can narrow the simulcast envelope when interrupted by a setParameters; sRD(simulcast offer) can narrow the simulcast envelope when interrupted by a setParameters; a simulcast setParameters followed by a sRD(unicast answer) results in keeping the first encoding; sRD(unicast answer) interrupted by setParameters(simulcast) results in keeping the first encoding; sRD(unicast reoffer) interrupted by setParameters(simulcast) results in keeping the first encoding; sRD(simulcast answer) interrupted by a setParameters does not result in losing modifications from the setParameters to the encodings that remain; addTrack, then a unicast setParameters, then sRD(simulcast offer) results in simulcast without the settings from setParameters; addTrack, then sRD(simulcast offer) interrupted by a unicast setParameters results in simulcast without the settings from setParameters; getParameters, then sLD(unicast answer) interrupted by a simulcast setParameters results in unicast; Success task for setLocalDescription(answer) clears [[LastReturnedParameters]]; Success task for setRemoteDescription(offer) clears [[LastReturnedParameters]]; Success task for setRemoteDescription(answer) clears [[LastReturnedParameters]]; addTrack, then rollback of sRD(simulcast offer), brings us back to having a single encoding without any previously set parameters; rollback of a remote offer that disabled a previously negotiated simulcast should restore simulcast along with any previously set parameters; rollback of sRD(simulcast offer) interrupted by setParameters(simulcast) brings us back to having a single encoding without any previously set parameters.

### `simulcast/setParameters-maxFramerate.https.html`, 1 case

- **Sending several sizes from this side, for which there is no API** (1): Simulcast setParameters maxFramerate reduces the framerate.

### `simulcast/vp8.https.html`, 1 case

- **Sending several sizes from this side, for which there is no API** (1): VP8 simulcast setup with two streams.

### `simulcast/vp9-scalability-mode.https.html`, 2 cases

- **Sending several sizes from this side, for which there is no API** (2): VP9 simulcast setup with two streams and L1T2 set; case 2.

### `simulcast/vp9.https.html`, 1 case

- **Sending several sizes from this side, for which there is no API** (1): VP9 simulcast setup with two streams.
