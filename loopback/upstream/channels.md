# What WebRTC and the browsers test about channels and connections

Every case of WebRTC's own tests (at a99b1de360ea) and of WPT's `webrtc/` (at 970f4ae8f727, the same as at 14382e808f9e) that isn't about audio and video,
and what this library does about it. `media.md` has the others.

- **covered**: the test named would fail if an app of this library could no longer rely on that. For WPT, which has several cases in a file, that's about
  those an app can see anything of.
- **to be ported**: it applies, and nothing tests it yet.
- **not ours**: it's inside the web view, or an app can't do it.

905 cases: 160 covered, 96 to be ported, 275 not ours, 374 about audio and video.

## pc/data_channel_integrationtest.cc

40 cases: 20 covered, 12 to be ported, 8 not ours, 0 about audio and video.

| Case | | |
|---|---|---|
| DataChannelWhileDisconnected | **to be ported** | the same without an ICE restart |
| DataChannelWhileDisconnectedIceRestart | covered | `UpstreamRenegotiationTests.dataSentInAnOutageArrives` |
| EndToEndCallWithSctpDataChannel | covered | `CallServerTest.sendsAndReceivesOnOneConnection` |
| EndToEndCallWithSctpDataChannelVariousSizes | covered | `UpstreamTests.sendsVariousSizes` |
| EndToEndCallWithSctpDataChannelOversizedMessage | covered | `UpstreamTests.followsTheOtherSidesMaximum` |
| SendFromOnDataChannelSucceeds | covered | `UpstreamChannelTests.anIncomingChannelCanSendAtOnce` |
| EndToEndCallWithSctpDataChannelFullBuffer | covered | `UpstreamTests.deliversAFullBufferOfTextOnClose` |
| EndToEndCallWithSctpDataChannelEmptyMessages | covered | `Loopback.carriesEmptyMessages` |
| EndToEndCallWithSctpDataChannelLowestSafeMtu | **to be ported** | with a network that drops larger packets |
| EndToEndCallWithSctpDataChannelHarmfulMtu | **to be ported** | what an app sees of it; nothing may be lost without a word |
| CalleeClosesSctpDataChannel | covered | `UpstreamTests.theAnsweringSideCanClose` |
| SctpDataChannelConfigSentToOtherSide | covered | `UpstreamChannelTests.theOtherSideGetsTheConfiguration` |
| StressTestUnorderedSctpDataChannel | covered | `UpstreamTests.sendsUnordered` |
| StressTestOpenCloseChannelNoDelay | covered | `UpstreamChannelTests.manyChannelsOpenAndCloseFromBothSides` |
| StressTestOpenCloseChannelWithDelay | **to be ported** | with a network that takes 20 ms, give or take 5 |
| SctpDataChannelToAudioVideoUpgrade | **to be ported** | the microphone starts while a channel is busy, and a web page adds audio to a call with channels |
| ClosingConnectionStopsPacketFlow | **to be ported** | counted by the made-up network |
| DtlsRoleIsSetNormally | covered | `UpstreamChannelTests.channelsOfBothSidesStayApart` |
| DtlsRoleIsSetWhenReversed | **to be ported** | the main channel is known by its id, which depends on the role |
| DtlsRoleIsSetWhenReversedWithChannelCollision | **to be ported** | the main channel is known by its id, which depends on the role |
| TransportStatsReportedForDataChannelOnlyConnection | covered | `Loopback.tellsHowItIsDoing` |
| CreateDataChannelInvalidatesStatsCache | **to be ported** | a channel that just opened is in `stats()` |
| QueuedPacketsGetDeliveredInReliableMode | **to be ported** | what's sent in an outage, for each kind of channel |
| QueuedPacketsGetDroppedInUnreliableMode | **to be ported** | what's sent in an outage, for each kind of channel |
| QueuedPacketsGetDroppedInLifetimeLimitedMode | **to be ported** | what's sent in an outage, for each kind of channel |
| EndToEndCallWithBundledSctpDataChannel | covered | `CallServerTest.sendsAndReceivesOnOneConnection` |
| EndToEndCallWithDataChannelOnlyConnects | covered | `Loopback.carriesMessages` |
| DataChannelClosesWhenClosed | covered | `UpstreamChannelTests.closingAChannelClosesItOnTheOtherSide` |
| DataChannelClosesWhenClosedReverse | covered | `UpstreamChannelTests.closingAChannelClosesItOnTheOtherSide` |
| DataChannelClosesWhenPeerConnectionClosed | covered | `UpstreamChannelTests.closingTheConnectionClosesManyChannels` |
| DtlsRestartOneCalleAtATime | covered | page test “what is out of date or of another connection is refused, and changes nothing” |
| DtlsRestartTwoActiveCallees | covered | page test “what is out of date or of another connection is refused, and changes nothing” |

Not ours:

- **The API can't do it: a connection has a line for channels from its first offer on, or never** AddSctpDataChannelInSubsequentOffer
- **The API can't do it: it needs WebRTC-Sctp-Snap, an experiment no web view turns on** EarlyDataChannelPacketsAreBufferedUntilAnswerApplied
- **Inside the web view: how it writes its SDP** DataChannelWorksWhenSpecCompliantSctpOfferReceived, VerifySdp
- **Inside the web view: the SDP comes from a web view, and never does that** ChangingSctpPortIsNotAllowed, ChangingSctpPortIsAllowedWithDtlsRestart
- **The API can't do it: a web view has no setting for the number of channels** ReducingMaxChannelsAtCaller, ReducingMaxChannelsAtCallee

## pc/peer_connection_data_channel_unittest.cc

9 cases: 3 covered, 0 to be ported, 6 not ours, 0 about audio and video.

| Case | | |
|---|---|---|
| CreateOfferWithNoDataChannelsGivesNoDataSection | covered | page test “a connection without a main channel offers none, and takes one the other side opens” |
| CreateAnswerWithRemoteSctpDataChannelIncludesDataSection | covered | `Loopback.carriesMessages` |
| NegotiationDoesNotReopenSctpStreams | covered | `RenegotiationTests.channelsGoOnThroughNewOffers` |

Not ours:

- **Inside the web view: how it writes its SDP** InternalSctpTransportDeletedOnTeardown, SctpContentAndTransportNameSetCorrectly, SctpPortPropagatedFromSdpToTransport, ModernSdpSyntaxByDefault, ObsoleteSdpSyntaxIfSet
- **The API can't do it: the first offer can't be taken back** DataChannelsUseTheTransportCreatedAfterRollback

## pc/sctp_utils_unittest.cc

7 cases: 0 covered, 0 to be ported, 7 not ours, 0 about audio and video.

Not ours:

- **Inside the web view: the bytes that announce a channel. What they carry is tested by `UpstreamChannelTests.theOtherSideGetsTheConfiguration`.** WriteParseOpenMessageWithOrderedReliable, WriteParseOpenMessageWithMaxRetransmitTime, WriteParseOpenMessageWithMaxRetransmits, WriteParseOpenMessageWithPriority, WriteParseAckMessage, TestIsOpenMessage, Basics

## pc/peer_connection_end_to_end_unittest.cc

13 cases: 8 covered, 2 to be ported, 1 not ours, 2 about audio and video.

| Case | | |
|---|---|---|
| CreateDataChannelBeforeNegotiate | covered | `UpstreamChannelTests.channelsOfBothSidesStayApart` |
| CreateDataChannelAfterNegotiate | covered | `UpstreamChannelTests.channelsOfBothSidesStayApart` |
| CreateDataChannelLargeTransfer | covered | `UpstreamTests.sendsVariousSizes` |
| DataChannelIdAssignment | covered | `UpstreamChannelTests.channelsOfBothSidesStayApart` |
| MessageTransferBetweenTwoPairsOfDataChannels | covered | `UpstreamChannelTests.channelsOfBothSidesStayApart` |
| DataChannelFromOpenWorksAfterPreviousChannelClosed | covered | `UpstreamChannelTests.channelsOpenEchoAndCloseRepeatedly` |
| CloseDataChannelRemotelyWhileNotReferenced | **to be ported** | the app forgets an arriving channel, and the other side closes it |
| TooManyDataChannelsOpenedBeforeConnecting | **to be ported** | more channels than SCTP has; each has to open or say why not |
| MaxMessageSizePropagated | covered | `UpstreamTests.followsTheOtherSidesMaximum` |
| CanRestartIce | covered | `RenegotiationTests.channelsGoOnThroughNewOffers` |

Not ours:

- **Inside the web view: its keys and ciphers** CallWithSdesKeyNegotiation

About audio and video, see [media.md](media.md): Call, CallWithCustomCodec

## pc/peer_connection_ice_unittest.cc

57 cases: 31 covered, 7 to be ported, 19 not ours, 0 about audio and video.

| Case | | |
|---|---|---|
| OfferContainsGatheredCandidates | covered | `UpstreamTrickleTests.candidatesOfOneSideAreEnough` |
| AnswerContainsGatheredCandidates | covered | `TrickleTests.onlyTheOfferingSideTrickles` |
| CanSetRemoteSessionDescriptionWithRemoteCandidates | covered | `Loopback.carriesMessages` |
| SetRemoteDescriptionFailsIfNoIceCredentials | **to be ported** | an SDP without `a=ice-ufrag` is refused, first and later |
| NoIceCandidatesBeforeSetLocalDescription | covered | unit test `aSideThatDoesNotTrickleHandsOverNoCandidates` |
| NoIceCandidatesBeforeAnswerSetAsLocalDescription | covered | unit test `aSideThatDoesNotTrickleHandsOverNoCandidates` |
| CannotAddCandidateWhenRemoteDescriptionNotSet | covered | page test “candidates wait for the other side's description, whatever comes before it” |
| CannotAddCandidateWhenPeerConnectionClosed | covered | `UpstreamTrickleTests.refusesCandidatesAfterClosing` |
| DuplicateIceCandidateIgnoredWhenAdded | **to be ported** | each candidate comes twice |
| CandidateInSubsequentOfferIsAddedToRemoteDescription | covered | `RenegotiationTests.channelsGoOnThroughNewOffers` |
| TrickledSingleCandidateAddedToRemoteDescription | covered | `TrickleTests.bothSidesTrickle` |
| TwoTrickledCandidatesAddedToRemoteDescription | covered | `TrickleTests.bothSidesTrickle` |
| AsyncAddIceCandidateIsAddedToRemoteDescription | covered | `TrickleTests.bothSidesTrickle` |
| AsyncAddIceCandidateCompletesImmediatelyIfNoPendingOperation | covered | page test “candidates wait for the other side's description, whatever comes before it” |
| AsyncAddIceCandidateCompletesWhenPendingOperationCompletes | covered | page test “candidates wait for the other side's description, whatever comes before it” |
| AsyncAddIceCandidateCompletesInOrder | covered | page test “candidates wait for the other side's description, whatever comes before it” |
| AsyncAddIceCandidateWaitsForResultDeliveryBeforeStartingNextOperation | covered | page test “candidates wait for the other side's description, whatever comes before it” |
| AsyncAddIceCandidateFailsBeforeSetRemoteDescription | covered | page test “candidates wait for the other side's description, whatever comes before it” |
| AsyncAddIceCandidateFailsIfPeerConnectionDestroyed | covered | `UpstreamTrickleTests.refusesCandidatesAfterClosing` |
| IceRestartOfferClearsExistingCandidate | covered | page test “a candidate waits for the description it belongs to, and one of an earlier description is refused” |
| IceRestartOfferCandidateReplacesExistingCandidate | covered | page test “a candidate waits for the description it belongs to, and one of an earlier description is refused” |
| LaterAnswerHasSameIceCredentialsIfNoIceRestart | covered | `RenegotiationTests.channelsGoOnThroughNewOffers` |
| RestartIceGeneratesNewCredentials | covered | `UpstreamRenegotiationTests.aRestartMakesFreshUfrags` |
| RestartIceWhileLocalOfferIsPendingGeneratesNewCredentialsInNextOffer | covered | `UpstreamRenegotiationTests.aRestartWaitsForTheAnswer` |
| RestartIceWhileRemoteOfferIsPendingGeneratesNewCredentialsInNextOffer | covered | `UpstreamRenegotiationTests.aRestartSurvivesTheOtherSidesOffer` |
| RestartIceTriggeredByRemoteSide | covered | `UpstreamRenegotiationTests.theOtherSidesRestartIsEnough` |
| RestartIceCausesNegotiationNeeded | covered | `UpstreamRenegotiationTests.aRestartMakesFreshUfrags` |
| RestartIceWhileLocalOfferIsPendingCausesNegotiationNeededWhenStable | covered | `UpstreamRenegotiationTests.aRestartWaitsForTheAnswer` |
| RestartIceWhileRemoteOfferIsPendingCausesNegotiationNeededWhenStable | covered | `UpstreamRenegotiationTests.aRestartSurvivesTheOtherSidesOffer` |
| RestartIceTriggeredByRemoteSideCauseNegotiationNotNeeded | covered | `UpstreamRenegotiationTests.theOtherSidesRestartIsEnough` |
| RestartIceTwiceDoesNotFireNegotiationNeededTwice | **to be ported** | two restarts in a row make one offer, and one after it another |
| RestartIceWhileOfferIsPendingCausesNegotiationNeededImmediately | **to be ported** | two restarts in a row make one offer, and one after it another |
| RestartIceTwiceDoesFireNegotiationNeededTwice | **to be ported** | two restarts in a row make one offer, and one after it another |
| TestIncludedInAnswer | covered | `UpstreamRenegotiationTests.theOtherSidesRestartIsEnough` |
| OfferFromLiteIceControlledAndAnswerFromFullIceControlling | **to be ported** | servers are ICE lite: Janus and LiveKit are tested, but no offer or answer that says `a=ice-lite` itself |
| OfferFromLiteIceControllingAndAnswerFromLiteIceControlled | **to be ported** | servers are ICE lite: Janus and LiveKit are tested, but no offer or answer that says `a=ice-lite` itself |
| IceRestartAfterRemoteAnswerChangesCredentials | covered | `UpstreamRenegotiationTests.aRestartMakesFreshUfrags` |
| PrefersMidOverMLineIndex | covered | `UpstreamTrickleTests.takesCandidatesThatSayLess` |

Not ours:

- **Inside the web view: the app never changes this side's own SDP, and doesn't see the state of gathering** SetLocalDescriptionFailsIfNoIceCredentials, OfferAnswerWithNoTransportsDoesNotChangeIceConnectionState, VerifyUfragPwdLength, CandidatesGeneratedForEachLocalInterface, CreateAnswerHasNewUfragPwdForOnlyMediaSectionWhichRestarted, IceCredentialsCreateOffer, IceCredentialsCreateAnswer, CloseDoesNotTransitionGatheringStateToComplete
- **Turned off there** DISABLED_ErrorOnInvalidRemoteIceCandidateAdded
- **The API can't do it: browsers can't take back candidates, or go on looking for them** CannotRemoveIceCandidatesWhenPeerConnectionClosed, AddRemoveCandidateWithEmptyTransportDoesNotCrash, RemoveCandidateRemovesFromRemoteDescription, LocalDescriptionUpdatedWhenContinualGathering, LocalCandidatesRemovedWhenNetworkDownIfGatheringContinually, LocalCandidatesNotRemovedWhenNetworkDownIfGatheringOnce
- **The API can't do it: no browser has these settings** SetStunCandidateKeepaliveInterval, SetStableWritableConnectionInterval, SetStableWritableConnectionInterval_FailsValidation, SetStableWritableConnectionInterval_DefaultValue_FailsValidation

## pc/peer_connection_stability_integrationtest.cc

3 cases: 0 covered, 0 to be ported, 0 not ours, 3 about audio and video.

About audio and video, see [media.md](media.md): BasicOfferAnswerPayloadTypesStable, DISABLED_BasicOfferAnswerPayloadTypesStable, DumpAsResultingCodecListProducesExpectedOutput

## pc/peer_connection_bundle_unittest.cc

28 cases: 0 covered, 0 to be ported, 28 not ours, 0 about audio and video.

Not ours:

- **Inside the web view: how lines share a link. The API has no bundle policy.** TwoCandidatesForEachTransportWhenNoBundleNoRtcpMux, OneCandidateForEachTransportWhenNoBundleButRtcpMux, OneCandidateOnlyOnFirstTransportWhenBundleAndRtcpMux, MaxBundleNotSupportedInAnswer, VerifyTransportsBeforeAndAfterSettingRemoteAnswer, TransportsSameForMaxBundleWithBundleInRemoteOffer, NeverCreateRtcpTransportWithRtcpMuxRequired, CreateRtcpTransportOnlyBeforeAnswerWithRtcpMuxNegotiate, FailToSetDescriptionWithBundleAndNoRtcpMux, IgnoreCandidatesForUnusedTransportWhenBundling, BundleOnFirstMidInAnswer, ApplyDescriptionWithSameSsrcsBundledFails, ApplyDescriptionWithSameSsrcsUnbundledSucceeds, RejectDescriptionChangingBundleTag, RemovingContentAndRejectBundleGroup, AddContentToBundleGroupInAnswerNotSupported, RejectBundleGroupWithNonExistingMid, RemoveContentFromBundleGroup, EmptyBundleGroupCreatedInAnswerWhenAppropriate, MultipleBundleGroups, AddNonBundledSection, ReofferKeepsBundleTagWhenFirstMediaSectionIsRecycled, ReofferKeepsBundleTagThatTheAnswerSelected, AnswerSelectsChangedBundleTag, AnswerSelectsBundleTagOfRecycledMediaSection, AnswerSelectsNextBundleTagWhenTaggedSectionIsRejected
- **The API can't do it: it has no bundle policy** FailToSetRemoteOfferWithNoBundleWhenBundlePolicyMaxBundle
- **Turned off there** DISABLED_SuccessfullyNegotiateMaxBundleIfBundleTransportMediaRejected

## pc/peer_connection_signaling_unittest.cc

96 cases: 17 covered, 23 to be ported, 42 not ours, 14 about audio and video.

| Case | | |
|---|---|---|
| SetLocalOfferTwiceWorks | covered | page test “an offer goes out again as it is until it is answered, and the next is a new one” |
| SetRemoteOfferTwiceWorks | **to be ported** | the other side's offer arrives twice |
| FailToSetNullRemoteDescription | covered | `Loopback.refusesABadDescription` |
| CreateOffer | covered | `Loopback.carriesMessages` |
| CreateAnswer | covered | `Loopback.carriesMessages` |
| SetLocalOffer | covered | `Loopback.carriesMessages` |
| SetLocalAnswer | covered | `Loopback.carriesMessages` |
| SetRemoteOffer | covered | `Loopback.carriesMessages` |
| SetRemoteAnswer | covered | `Loopback.carriesMessages` |
| CreateAnswerFailsIfStable | **to be ported** | `acceptAnswer` without an offer, and after the answer was taken |
| SessionVersionIncrementedInSubsequentDifferentOffer | covered | `RenegotiationTests.refusesWhatIsOutOfDate` |
| SessionVersionIncrementedInSubsequentDifferentAnswer | covered | `RenegotiationTests.refusesWhatIsOutOfDate` |
| CreateOffersAndShutdown | **to be ported** | `close()` before, during and after `createOffer`, which has to throw or return, never hang |
| CloseCreateOfferAndShutdown | **to be ported** | `close()` before, during and after `createOffer`, which has to throw or return, never hang |
| ImplicitCreateOfferAndShutdown | **to be ported** | `close()` before, during and after `createOffer`, which has to throw or return, never hang |
| CloseBeforeImplicitCreateOfferAndShutdown | **to be ported** | `close()` before, during and after `createOffer`, which has to throw or return, never hang |
| CloseAfterImplicitCreateOfferAndShutdown | **to be ported** | `close()` before, during and after `createOffer`, which has to throw or return, never hang |
| CloseInSetLocalOfferCompleteCallback | **to be ported** | `close()` the moment `createOffer`, `acceptOffer` or `acceptAnswer` returns |
| CloseInSetLocalAnswerCompleteCallback | **to be ported** | `close()` the moment `createOffer`, `acceptOffer` or `acceptAnswer` returns |
| CloseInSetRemoteAnswerCompleteCallback | **to be ported** | `close()` the moment `createOffer`, `acceptOffer` or `acceptAnswer` returns |
| CreateOfferBlocksSetRemoteDescription | covered | page test “when both sides offer, the one that offered first goes on” |
| CreateOfferWaitsForResultDeliveryBeforeStartingNextOperation | covered | page test “when both sides offer, the one that offered first goes on” |
| CreateAnswerWaitsForResultDeliveryBeforeStartingNextOperation | covered | page test “when both sides offer, the one that offered first goes on” |
| SetLocalDescriptionWaitsForResultDeliveryBeforeStartingNextOperation | covered | page test “when both sides offer, the one that offered first goes on” |
| ParameterlessSetLocalDescriptionCloseBeforeCreatingOffer | **to be ported** | `close()` before, during and after `createOffer`, which has to throw or return, never hang |
| ParameterlessSetLocalDescriptionCloseWhileCreatingOffer | **to be ported** | `close()` before, during and after `createOffer`, which has to throw or return, never hang |
| ShouldFireNegotiationNeededWhenNoChangesArePending | covered | page test “an ICE restart waits until the offer under way is answered” |
| SuppressNegotiationNeededWhenOperationChainIsNotEmpty | covered | page test “an ICE restart waits until the offer under way is answered” |
| SuppressNegotiationNeededWhenSignalingStateIsNotStable | covered | page test “an ICE restart waits until the offer under way is answered” |
| LoopbackSdpIsPossible | **to be ported** | an app that hands its own offer back to itself |
| TeardownInOnRenegotiationNeededDuringRestartIce | **to be ported** | `close()` while collecting `offers` |
| TeardownInOnIceCandidate | **to be ported** | `close()` while collecting `candidates` |
| TeardownInOnIceConnectionChangeDuringConnectivity | **to be ported** | `close()` while collecting `state`, also when it's closing |
| TeardownInOnDataChannel | **to be ported** | `close()` while collecting `incomingChannels` |
| ReentrantTeardownInOnIceConnectionChangeDuringClose | **to be ported** | `close()` while collecting `state`, also when it's closing |
| ReentrantTeardownInOnConnectionChangeDuringClose | **to be ported** | `close()` while collecting `state`, also when it's closing |
| TeardownInOnRenegotiationNeededAfterSetLocalAnswer | **to be ported** | `close()` while collecting `offers` |
| TeardownInOnRenegotiationNeededAfterSetRemoteAnswer | **to be ported** | `close()` while collecting `offers` |
| ReentrantCloseInOnIceConnectionChangeCompletesTeardown | **to be ported** | `close()` while collecting `state`, also when it's closing |
| ReentrantCloseInOnConnectionChangeCompletesTeardown | **to be ported** | `close()` while collecting `state`, also when it's closing |

Not ours:

- **Inside the web view: steps an app of this library can't take one by one** FailToSetNullLocalDescription, CreateOfferWithWebApiSignalingStateRestriction, InitiatorFlagSetOnCallerAndNotOnCallee, ParameterlessSetLocalDescriptionCreatesOffer, ParameterlessSetLocalDescriptionCreatesAnswer, ParameterlessSetLocalDescriptionFullExchange, UnsupportedContentType, MidAttributeMaxLength, DtlsTransportsInstantiateInOfferAnswer, DtlsTransportsMergeWhenBundled, DtlsTransportsAreSeparateeWhenUnbundled, ParameterlessSetLocalDescriptionUsesLastCreatedOffer
- **The API can't do it: it has no provisional answers** SetLocalPrAnswer, SetRemotePrAnswer
- **C++ only: observers, and who frees them. What's left of it for an app is `close()` right after each step, which is to be ported.** ImplicitCreateOfferAndShutdownWithOldObserver, CloseBeforeImplicitCreateOfferAndShutdownWithOldObserver, CloseAfterImplicitCreateOfferAndShutdownWithOldObserver, SetLocalDescriptionNewObserverIsInvokedImmediately, SetLocalDescriptionOldObserverIsInvokedInAPostedMessage, SetRemoteDescriptionExecutesImmediately, ReleaseInSetLocalOfferCompleteCallback, ReleaseInSetLocalAnswerCompleteCallback, ReleaseInImplicitSetLocalOfferCompleteCallback, ReleaseInRejectedMungedSetLocalDescriptionCallback, ReleaseInSetRemoteAnswerCompleteCallback, CloseAndReleaseInSetRemoteAnswerCompleteCallback, ReleaseInFailedSetRemoteAnswerCompleteCallback, ReleaseInSetRemoteAnswerCompleteCallbackFromOtherThread, SetLocalDescriptionExecutesImmediatelyUsingOldObserver, SetLocalDescriptionExecutesImmediatelyUsingNewObserver, SetLocalDescriptionExecutesImmediatelyInsideCreateOfferCallback
- **The API can't do it: an app doesn't hear of these** TeardownInOnRenegotiationNeededDuringCreateDataChannel, TeardownInOnRenegotiationNeededDuringSetConfiguration, TeardownInOnSignalingChangeDuringSetLocalOffer, TeardownInOnSignalingChangeDuringSetRemoteOffer, TeardownInOnIceGatheringChange, ReentrantTeardownInOnSignalingChangeDuringClose, ReentrantTeardownInOnInterestingUsageDuringClose, TeardownInOnSignalingChangeDuringRollback, TeardownInOnSignalingChangeDuringSetLocalAnswer, ReentrantCloseInOnSignalingChangeCompletesTeardown, ReentrantCloseInOnInterestingUsageCompletesTeardown

About audio and video, see [media.md](media.md): ReceiveFlexFec, ReceiveFlexFecReoffer, RtxReofferApt, TeardownInOnRenegotiationNeededDuringAddTrack, TeardownInOnAddTrackStopsSubsequentTracks, TeardownInOnRemoveTrackStopsSubsequentRemovals, TeardownInOnAddStreamStopsSubsequentStreams, TeardownInOnRemoveStreamStopsSubsequentStreams, TeardownInOnRenegotiationNeededDuringLocalStreamChange, TeardownInOnNegotiationNeededEventDuringAddTransceiver, TeardownInOnTrackStopsSubsequentTracks, TeardownInOnRemoveTrackDuringRollback, TeardownInOnRemoveTrackDuringSetLocalAnswer, NoRenegotiationNeededWhileSettingOfferThatRejectsMSection

## pc/peer_connection_jsep_unittest.cc

108 cases: 13 covered, 2 to be ported, 18 not ours, 75 about audio and video.

| Case | | |
|---|---|---|
| DataOnlyInitialOffer | covered | `Loopback.carriesMessages` |
| MultipleDataChannelsCreateOnlyOneDataSection | covered | `UpstreamChannelTests.channelsOfBothSidesStayApart` |
| DataChannelDoesNotRecycleMediaSection | covered | `RenegotiationTests.channelsGoOnThroughNewOffers` |
| CalleeDoesReoffer | covered | `RenegotiationTests.channelsGoOnThroughNewOffers` |
| AnswerBeforeOfferFails | **to be ported** | `acceptAnswer` without an offer, and after the answer was taken |
| LegacyNoMidTwoRemoteOffers | **to be ported** | two offers without `a=mid`, as other libraries may send them |
| RollbackSupportedInUnifiedPlan | covered | page test “when both sides offer, the one that offered first goes on” |
| RollbackImplicitly | covered | page test “when both sides offer, the one that offered first goes on” |
| RollbackImplicitlyNegotatiationNotNeeded | covered | page test “when both sides offer, the one that offered first goes on” |
| RollbackImplicitlyAndNegotiationNeeded | covered | page test “when both sides offer, the one that offered first goes on” |
| AttemptToRollbackImplicitly | covered | page test “when both sides offer, the one that offered first goes on” |
| RollbackToNegotiatedStableState | covered | page test “when both sides offer, the one that offered first goes on” |
| RollbackAfterMultipleSLD | covered | page test “when both sides offer, the one that offered first goes on” |
| NoRollbackNeeded | covered | page test “when both sides offer, the one that offered first goes on” |
| DataChannelImplicitRollback | covered | page test “when both sides offer, the one that offered first goes on” |

Not ours:

- **Inside the web view: how it writes its SDP** CreateOfferGeneratesUniqueMidIfAlreadyTaken, CreateOfferGeneratesUniqueMidForDataSectionIfAlreadyTaken, SetLocalDescriptionFailsMissingMid, RollbackHasToDestroyTransport, RollbackDestroysTransportOfNewUnbundledSection, BundleOnlySectionDoesNotNeedRtcpMux, RtcpMuxNotNegotiated
- **Gone from browsers: Plan B** TwoVideoPlanBToUnifiedPlanFails, OneVideoUnifiedPlanToTwoVideoPlanBFails, RollbackNotSupportedInPlanB
- **The API can't do it: an app can't take back an offer, only this library's page does when both sides offer** RollbackFailsInStableState, RollbackToStableStateAndClearLocalOffer, RollbackToStableStateAndClearRemoteOffer, RollbackRemoteDataChannelThenAddTransceiver, RollbackRemoteDataChannelThenAddTransceiverAndDataChannel, RollbackRemoteDataChannelThenAddDataChannel, RollbackRemoteTransceiverThenAddDataChannel, RollbackRemoteTransceiverThenAddDataChannelAndTransceiver

About audio and video, see [media.md](media.md): EmptyInitialOffer, AudioOnlyInitialOffer, VideoOnlyInitialOffer, MediaSectionsInInitialOfferOrderedCorrectly, MediaSectionsInInitialOfferHaveDifferentMids, StoppedTransceiverHasNoMediaSectionInInitialOffer, SetLocalEmptyOfferCreatesNoTransceivers, SetLocalOfferSetsTransceiverMid, SetRemoteOfferCreatesTransceivers, SetRemoteOfferReusesTransceiverFromAddTrack, SetRemoteOfferDoesNotReuseTransceiverIfDirectionSendOnly, SetRemoteOfferDoesNotReuseTransceiverFromAddTransceiver, SetRemoteOfferDoesNotReuseTransceiverOfWrongType, SetRemoteOfferDoesNotReuseStoppedTransceiver, SetRemoteOfferReusesTransceiversOfBothTypes, CreateAnswerHasSameMidsAsOffer, CreateAnswerRejectsStoppedTransceiver, CreateAnswerNegotiatesDirection, SetLocalAnswerUpdatesCurrentDirection, SetRemoteAnswerUpdatesCurrentDirection, ChangeDirectionFromRecvOnlyToSendRecvDoesNotBreakVideoNegotiation, ChangeDirectionFromRecvOnlyToSendRecvDoesNotBreakAudioNegotiation, SettingTransceiverInactiveDoesNotStopIt, ReOfferMediaSectionForAssociatedStoppedTransceiverIsRejected, StoppingTransceiverInOfferStopsTransceiverOnRemoteSide, CreateOfferDoesNotRecycleMediaSectionIfFirstStopped, RecycleMediaSectionWhenStoppingTransceiverOnAnswerer, CreateOfferRecyclesWhenOfferingTwice, CurrentLocalAndCurrentRemoteRejected, CurrentRemoteOnlyRejected, CurrentLocalOnlyRejected, PendingLocalRejectedAndNoRemote, PendingLocalRejectedAndNotRejectedRemote, LocallyRejectedTransceiverDoesNotCrash, PendingRemoteRejectedAndNoLocal, PendingRemoteRejectedAndNotRejectedLocal, AudioTrackAddedAfterDataSectionInReoffer, OfferAnswerWithChangedMids, AddingTrackWithAddTrackSpecifiesTrackId, AddingTrackWithAddTransceiverSpecifiesRandomTrackId, NoMsidInOfferIfTransceiverDirectionHasNoSend, NoMsidInAnswerIfNoRespondingTracks, IncludeMsidEvenIfDirectionHasChanged, RemoveMsidIfTransceiverStopped, RtpReceiverCreatedBySetRemoteDescriptionHasGeneratedTrackId, RtpReceiverCreatedBySetRemoteDescriptionHasSignaledTrackIdWhenDisabled, RtpReceiverCreatedBeforeSetRemoteDescriptionKeepsId, SetRemoteOfferWithOneTrackNoStreamFiresOnAddTrack, SetRemoteOfferWithOneTrackOneStreamFiresOnAddTrack, SetRemoteOfferWithTwoTracksSameStreamFiresOnAddTrack, SetRemoteOfferWithOneTrackTwoStreamFiresOnAddTrack, CurrentDirectionResetWhenRtpTransceiverStopped, LegacyNoMidAudioOnlyOffer, LegacyNoMidAudioVideoOffer, LegacyNoMidAudioOnlyAnswer, LegacyNoMidAudioVideoAnswer, RollbackRemovesTransceiver, RollbackKeepsTransceiverAndClearsMid, RollbackKeepsTransceiverAfterAddTrackEvenWhenTrackIsNulled, RollbackRestoresMid, RollbackRestoresInitSendEncodings, RollbackDoesNotAffectSendEncodings, RollbackRestoresMidAndRemovesTransceiver, RollbackHasNoEffectOnStableTransceivers, ImplicitlyRollbackTransceiversWithSameMids, RollbackLocalDirectionChange, RollbackRemoteDirectionChange, RollbackRestoresFiredDirectionAndOnTrackCanFireAgain, RollbackFromInactiveToReceivingMakesOnTrackFire, RollbackRestoringStreamMakesOnTrackFire, RollbackOfLocalOfferAfterLocalAnswerKeepsSender, RollbackMultipleStreamChanges, RollbackFollowedByAddTrack, RollbackAfterSetParametersDoesNotStopAudio, OfferRollbackRemoveReoffer

## pc/peer_connection_interface_unittest.cc

123 cases: 21 covered, 3 to be ported, 35 not ours, 64 about audio and video.

| Case | | |
|---|---|---|
| CreatePeerConnectionWithDifferentIceTransportsTypes | covered | `Loopback.usesOnlyTurnServers` |
| CreateOfferReceiveAnswer | covered | `Loopback.carriesMessages` |
| ReceiveOfferCreateAnswer | covered | `Loopback.carriesMessages` |
| Renegotiate | covered | `RenegotiationTests.channelsGoOnThroughNewOffers` |
| IceCandidates | covered | `Loopback.carriesMessages` |
| GetRTCStatsBeforeAndAfterCalling | covered | `UpstreamStatsTests.statsWorkOnNewAndClosedConnections` |
| CreateSctpDataChannel | covered | `Loopback.carriesMessages` |
| CreateSctpDataChannelWhenClosed | covered | `UpstreamChannelTests.aClosedConnectionGivesClosedChannels` |
| CreateSctpDataChannelWithMinusOne | covered | unit test `anIdHasARange` |
| CreateSctpDataChannelShouldFailForInvalidConfig | covered | unit test `aLabelAndAProtocolHaveAMaximum` |
| CreateSctpDataChannelWithInvalidIdShouldFail | covered | unit test `anIdHasARange` |
| SctpDuplicatedLabelAllowed | covered | `UpstreamChannelTests.channelsCanHaveTheSameLabel` |
| TestRejectSctpDataChannelInAnswer | covered | `NoChannelTests.endsIfChannelsAreAllItHas` |
| ReceiveFireFoxOffer | **to be ported** | an offer as Firefox writes it |
| SetConfigurationReturnsSyntaxErrorFromBadIceUrls | **to be ported** | a `PeerConfig` with a bad address of a server, or a TURN server without a password: the first step fails and says why |
| SetConfigurationReturnsInvalidParameterIfCredentialsMissing | **to be ported** | a `PeerConfig` with a bad address of a server, or a TURN server without a password: the first step fails and says why |
| CloseAndTestStreamsAndStates | covered | unit test `theEndEndsEveryStep` |
| CloseAndTestMethods | covered | unit test `theEndEndsEveryStep` |
| CloseAndGetStats | covered | `UpstreamStatsTests.statsWorkOnNewAndClosedConnections` |
| CurrentAndPendingDescriptions | covered | page test “an answer says which offer it is for” |
| OffersAndAnswersHaveTrickleIceOption | covered | `UpstreamTrickleTests.candidatesSayWhereTheyBelong` |
| CreateOfferWithIceRestart | covered | `UpstreamRenegotiationTests.aRestartMakesFreshUfrags` |
| MediaSectionCountEnforcedForSubsequentOffer | covered | unit test `refusesAnOfferWithFarTooManyLines` |
| TestCreateAndClose | covered | unit test `closingFreesThePageOnce` |

Not ours:

- **The API can't do it: `PeerConfig` is fixed once a connection is made** CreatePeerConnectionWithDifferentConfigurations, CreatePeerConnectionWithPooledCandidates, CreatePeerConnectionAppliesNetworkConfigToPortAllocator, GetConfigurationAfterCreatePeerConnection, GetConfigurationAfterSetConfiguration, SetConfigurationFailsAfterClose, SetConfigurationChangesIceServers, SetConfigurationChangesCandidateFilter, SetConfigurationChangesPruneTurnPortsFlag, SetConfigurationChangesIceCheckInterval, SetConfigurationChangesSurfaceIceCandidatesOnIceTransportTypeChanged, SetConfigurationCreatesPooledSessionCorrectly, CantChangePoolSizeAfterSetLocalDescription, ExtraPooledSessionsDiscardedAfterApplyingAnswer, LocalAnswerTakesPooledSessionBeforePoolIsDiscarded, PooledSessionsDiscardedAfterClose, SetConfigurationReturnsInvalidModificationError, SetConfigurationReturnsRangeErrorForBadCandidatePoolSize, UnmodifiedSetConfigurationSucceeds, SetConfigurationSucceedsWithMatchingCryptoOptions, SetConfigurationFailsWithMismatchingCryptoOptions, SetConfigurationCausingIceRestart, SetConfigurationNotCausingIceRestart, TestDefaults, ComparisonOperators
- **The API can't do it: it has no provisional answers** CreateOfferReceivePrAnswerAndAnswer, ReceiveOfferCreatePrAnswerAndAnswer
- **Turned off there** DISABLED_TestRejectSctpDataChannelInAnswer, DISABLED_SetConfigurationCausingPartialIceRestart, DISABLED_DataChannelOnlyOfferWithMaxBundlePolicy
- **C++ only: logs** StartAndStopLoggingToOutputAfterPeerConnectionClosed
- **Inside the web view: how it writes its SDP** IceRenominationNotOffered, IceRenominationOptionInOfferAndAnswer, CreateOfferWithRtpMux
- **The API can't do it: it has no bundle policy** DataChannelOnlyOfferWithMaxBundlePolicy

About audio and video, see [media.md](media.md): CnameGenerationInOffer, CnameGenerationInAnswer, AddStreams, AddedStreamsPresentInOffer, AddTrackRemoveTrack, AddTrackWithSendEncodings, AddTrackWithoutStream, AddTrackBeforeConnecting, AttachmentIdIsSetOnAddTrack, AttachmentIdIsSetOnAddStream, RenegotiateAudioOnly, CreateOfferAnswerWithInvalidStream, SsrcInOfferAnswer, AddTrackAfterAddStream, RemoveTrackAfterAddStream, CreateSenderWithStream, GetStatsForSpecificTrack, GetStatsForVideoTrack, GetStatsForInvalidTrack, ReceiveUpdatedAudioOfferWithBadCodecs, CreateSubsequentRecvOnlyOffer, CreateSubsequentInactiveOffer, UpdateRemoteStreams, AddRemoveTrackFromExistingRemoteMediaStream, RejectMediaContent, RemoveTrackThenRejectMediaContent, RecvonlyDescriptionDoesntCreateStream, SdpWithoutMsidCreatesDefaultStream, SendOnlySdpWithoutMsidCreatesDefaultStream, RemoveAlreadyGoneRemoteStream, SdpWithoutMsidAndStreamsCreatesDefaultStream, SdpWithMsidDontCreatesDefaultStream, DefaultTracksNotDestroyedAndRecreated, VerifyDefaultStreamIsNotRecreated, SdpWithMsidWithoutSsrcCreatesDefaultStream, SdpWithEmptyMsidAndSsrcCreatesDefaultStreamId, LocalDescriptionChanged, AddLocalStreamAfterLocalDescriptionChanged, ChangeSsrcOnTrackInLocalSessionDescription, SignalSameTracksInSeparateMediaStream, OnAddTrackCallback, CreateOfferWithOfferToReceiveConstraints, CreateAnswerWithOfferToReceiveConstraints, SetBitrateWithoutMinSucceeds, SetBitrateNegativeMinFails, SetBitrateCurrentLessThanMinFails, SetBitrateCurrentNegativeFails, SetBitrateOnNetworkThreadSucceeds, SetBitrateMaxLessThanCurrentFails, SetBitrateMaxLessThanMinFails, SetBitrateMaxNegativeFails, SetBitrateCurrentLessThanImplicitMin, SetBitrateAfterCloseFails, CreateOfferFailsWithInvalidOfferToReceiveAudio, CreateOfferFailsWithInvalidOfferToReceiveVideo, CreateOfferWithAudioVideoOptions, CreateOfferWithAudioOnlyOptions, CreateOfferWithVideoOnlyOptions, CreateOfferWithDefaultOfferAnswerOptions, MediaStreamAddTrackRemoveTrackRenegotiate, ExtmapAllowMixedIsConfigurable, RtpSenderSetDegradationPreferenceWithoutEncodings, TestDisablePrerendererSmoothingTrue, TestEnableExperimentCpuLoadEstimator

## Android: PeerConnectionEndToEndTest.java

8 cases: 3 covered, 0 to be ported, 2 not ours, 3 about audio and video.

| Case | | |
|---|---|---|
| testDataChannelOnlySession | covered | `Loopback.carriesMessages` |
| testSurfaceIceCandidatesBeforeIceGatheringStateComplete | covered | `TrickleTests.bothSidesTrickle` |
| testRollback | covered | page test “when both sides offer, the one that offered first goes on” |

Not ours:

- **The API can't do it: `PeerConfig` is fixed once a connection is made** testSetConfigurationUnchangedAfterSetLocalDescription, testSurfaceIceCandidatesWhenIceTransportTypeChanged

About audio and video, see [media.md](media.md): testCompleteSession, testTrackRemovalAndAddition, testRemoteStreamUpdatedWhenTracksAddedOrRemoved

## Android: PeerConnectionTest.java

15 cases: 0 covered, 6 to be ported, 5 not ours, 4 about audio and video.

| Case | | |
|---|---|---|
| testDisposeOnFactoryCreationThreadWaitsForTeardown | **to be ported** | `connect` and `close()` on the main thread, which mustn't block it |
| testDisposeInSdpObserverCallback | **to be ported** | `close()` the moment `createOffer`, `acceptOffer` or `acceptAnswer` returns |
| testDisposeInStatsCallback | **to be ported** | `close()` the moment `stats()` returns, and while it's asking |
| testDisposeDataChannelWithObserverInCallback | **to be ported** | `close()` of a channel, and of the connection, while collecting `incoming` |
| testCallInCallbackDuringPendingDispose | **to be ported** | `close()` while collecting `state`, and what's called after it |
| testDisposeInObserverCallback | **to be ported** | `close()` while collecting `state`, and what's called after it |

Not ours:

- **The API can't do it: `PeerConfig` is fixed once a connection is made, and has no certificates or ciphers** testIceServerChanged, testCreationWithConfig, testCreationWithCertificate, testCreationWithCryptoOptions, testDisposeInCertificateVerifierCallback

About audio and video, see [media.md](media.md): testDisposeTrackInCallbackDuringLegacyGetStats, testDisposeTrackInCallbackDuringSetTrack, testDisposeTrackInCallbackDuringSetEnabled, testDisposeTrackInCallbackDuringTeardownStartedInCallback

## pc/peer_connection_integrationtest.cc

160 cases: 4 covered, 9 to be ported, 45 not ours, 102 about audio and video.

| Case | | |
|---|---|---|
| IceRoleIsControlledAfterImplicitRollbackOfInitialOffer | **to be ported** | both sides make their first offer at once: what an app is told, and that a new connection works |
| EndToEndCallWithDtls | covered | `Loopback.carriesMessages` |
| IceStatesReachCompletion | covered | `Loopback.carriesMessages` |
| IceStatesReachCompletionWithRemoteHostname | **to be ported** | a candidate with a name instead of an address |
| IceStateSetupFailure | **to be ported** | a link that never comes up closes both sides with a `failure`, in WebRTC's time |
| NoDisconnectionDuringIceRestart | **to be ported** | `state` stays `OPEN` all the time |
| AddMediaToConnectedBundleDoesNotRestartIce | **to be ported** | a web page adds audio to a call with channels, and the channels go on |
| TCPUsedForTurnConnections | **to be ported** | a TURN server that's only there over TCP |
| MediaFlowsWhenCandidatesSetOnlyInSdp | covered | `Loopback.carriesMessages` |
| OnIceCandidateError | **to be ported** | a TURN server that refuses, that never answers, and that answers late |
| OnIceCandidateErrorWithEmptyAddress | **to be ported** | a TURN server that refuses, that never answers, and that answers late |
| OnIceCandidateErrorWithEmptyAddressForTurns | **to be ported** | a TURN server that refuses, that never answers, and that answers late |
| ImplicitRollbackVisitsStableState | covered | page test “when both sides offer, the one that offered first goes on” |

Not ours:

- **Inside the web view: its keys and ciphers** EndToEndCallWithEncryptedRtpHeaderExtensions, EndToEndCallWithDtls10, Dtls10CipherStatsAndUmaMetrics, Dtls12CipherStatsAndUmaMetrics, CallerDtls12ToCalleeDtls10, CallerDtls10ToCalleeDtls12, Aes128Sha1_32_CipherNotUsedWhenOnlyCallerSupported, Aes128Sha1_32_CipherNotUsedWhenOnlyCalleeSupported, Aes128Sha1_32_CipherUsedWhenSupported, NonGcmCipherUsedWhenGcmNotSupported, GcmCipherUsedWhenOnlyGcmSupported, EndToEndCallWithGcmCipher, DtlsPqc, DtlsPqcFieldTrial, CryptexStrippedFromReceivedAnswer, CryptexRenegotiation, DataChannelEncryptionDowngradeViaBundleDesyncInPrAnswer
- **Gone from browsers: Plan B and the old stats** GetAudioOutputLevelStatsWithOldStatsApi, GetAudioInputLevelStatsWithOldStatsApi, GetBytesReceivedStatsWithOldStatsApi, GetBytesSentStatsWithOldStatsApi, OldGetStatsAssociatesTrackIdForManyMediaSections, GetStatsForUnsignaledStreamWithOldStatsApi, TwoVideoUnifiedPlanToNoMediaPlanB
- **C++ only: logs and counters** MAYBE_VerifyBestConnection, RtcEventLogOutputWriteCalled, RtcEventLogOutputWriteCalledOnStop, RtcEventLogOutputWriteCalledOnClose, IceEventsGeneratedAndLoggedInRtcEventLog
- **The API can't do it: experiments no web view turns on** EndToEndCallWithIceRenomination, SpedWireTriggerStartsDtlsWithoutRemoteDescription, NoEarlyDtlsStartWhenSpedNotInAnswer
- **Inside the web view: how fast it connects, on a clock of its own** EndToEndConnectionTimeWithTurnTurnPair
- **Inside the web view: stats can be 50 ms old, which the library allows for** OnIceCandidateFlushesGetStatsCache, AddIceCandidateFlushesGetStatsCache, ConnectionStateChangeFlushesGetStatsCache
- **C++ only: parts an app of the C++ library can replace** TurnCustomizerUsedForTurnConnections, SSLCertificateVerifierUsedForTurnConnections, IceTransportFactoryUsedForConnections
- **The API can't do it: `PeerConfig` is fixed once a connection is made** RegatherAfterChangingIceTransportType
- **The API can't do it: it has no provisional answers** PrAnswerStateTransitions, PrAnswerStateTransitionsAsymmetric, PrAnswerStateTransitionsAsymmetricScrambled, BundleEstablishedInPrAnswerThenRemovedInFinalAnswer, RejectLocalPrAnswerWithoutRemoteFingerprintForUnbundledDataChannel

About audio and video, see [media.md](media.md): RtpReceiverObserverOnFirstPacketReceived, RtpReceiverObserverOnSourceChanged, RtpReceiverObserverOnFirstPacketReceivedAfterInactive, RtpReceiverObserverOnFirstPacketReceivedAfterImplicitRollback, RtpSenderObserverOnFirstPacketSent, DtmfSenderObserver, Send1280By720ResolutionAndReceive16To9AspectRatio, OneWayMediaCall, EndToEndCallWithSendOnlyVideo, EndToEndCallWithReceiveOnlyVideo, EndToEndCallAddReceiveVideoToSendOnlyCall, EndToEndCallAddSendVideoToReceiveOnlyCall, EndToEndCallRemoveReceiveVideoFromSendReceiveCall, EndToEndCallRemoveSendVideoFromSendReceiveCall, AudioToVideoUpgrade, AddAudioToVideoOnlyCall, BundlingEnabledWhileIceRestartOccurs, RotatedVideoWithCVOExtension, RotatedVideoWithoutCVOExtension, AnswererRejectsAudioSection, AnswererRejectsVideoSection, AnswererRejectsAudioAndVideoSections, VideoRejectedInSubsequentOffer, EnableAudioAfterRejecting, EndToEndCallWithoutSsrcOrMsidSignaling, EndToEndCallWithoutSsrcSignaling, EndToEndCallWithTwoVideoTracksAndNoSignaledSsrc, EndToEndCallWithTwoVideoTracksNoBundleNoSignaledSsrcAndNoMid, EndToEndCallWithTwoVideoTracksDemultiplexedByPayloadType, NoStreamsMsidLinePresent, NoStreamsMsidLineMissing, EndToEndCallForwardsCsrcs, EndToEndCallCanUpdateCsrcs, EndToEndCallWithTwoVideoTracks, EndToEndCallWithSpecCompliantMaxBundleOffer, NewGetStatsManyAudioAndManyVideoStreams, GetStatsForUnsignaledStreamWithNewStatsApi, GetMediaStatsForUnsignaledStreamWithNewStatsApi, ReceiverGetStatsForUnsignaledStreamAfterRenegotiation, ReceiverFollowsSsrcChangeOfUnsignaledStream, MediaContinuesFlowingAfterIceRestart, VideoFlowsAfterMediaSectionIsRejectedAndRecycled, MediaFlowsAfterEarlyWarmupWithCreateSender, MediaFlowsAfterEarlyWarmupWithAddTransceiver, CanSendRemoteVideoTrack, CodecNamesAreCaseInsensitive, GetSourcesAudio, GetSourcesVideo, ConcurrentUnsignaledSsrcPackets, UnsignaledSsrcGetSourcesAudio, UnsignaledSsrcGetSourcesVideo, UnsignaledSsrcGetSourcesNonEmptyIfMediaFlowing, UnsignaledSsrcGetParametersAudio, UnsignaledSsrcGetParametersVideo, GetParametersHasEncodingsBeforeNegotiation, RemoveAndAddTrackWithNewStreamId, DisableAndEnableAudioPlayout, DisableAudioPlayoutStillGeneratesAudioStats, DisableAndEnableAudioRecording, DISABLED_AudioKeepsFlowingAfterImplicitRollback, H264FmtpSpsPpsIdrInKeyframeParameterUsage, RenegotiateManyAudioTransceivers, DISABLED_RenegotiateManyVideoTransceivers, RenegotiateManyVideoTransceiversAndWatchAudioDelay, GetParametersHasInitEncodingsBeforeNegotiation, NoMediaLocalToNoMediaRemote, OneAudioLocalToNoMediaRemote, OneAudioOneVideoToNoMediaRemote, OneAudioOneVideoLocalToOneAudioOneVideoRemote, ReverseRolesOneAudioLocalToOneVideoRemote, NewTracksDoNotCauseNewCandidates, MediaCallWithoutMediaEngineFails, ReOfferWithStoppedBundleTaggedTransceiver, StopTransceiverRemovesDtlsTransports, StopTransceiverStopsAndRemovesTransceivers, StopTransceiverEndsIncomingAudioTrack, StopTransceiverEndsIncomingVideoTrack, EndToEndRtpSenderVideoEncoderSelector, EndToEndRtpSenderVideoEncoderSelectorSwitchCodec, AudioPacketLossCausesNack, VideoPacketLossCausesNack, OnlyOnePairWantsCorruptionScorePlumbingShouldFailToGetIt, BothPairsWantCorruptionScorePlumbing, CorruptionScorePlumbingShouldNotWorkWhenEncryptionIsOff, AbsCaptureTimestampShouldBeMeteredCorrectly, MungeOfferCodecAndReOfferWorks, MungeOfferCodecAndReOfferWorksWithSetCodecPreferencesIsAFootgun, SensibleRtxWithDuplicateCodecs, MungeRawPacketizationChangesSubsequentSections, OfferAnswerWithAddTrackAndTweak, OfferAnswerWithAddTransceiver, PerPeerConnectionHeaderExtensions, MungeOfferCodecAndReOfferCausesNoDuplicateId, MungeOfferCodecWithNonsenseFailsAtSetLocalDescription, FrameTransformerAppliedAfterRemoteOfferRollbackWithSameSsrc, FrameTransformerAppliedToUnsignaledSsrcOfSignaledReceiver, EndToEndAudioCallWithSsrcZero, EndToEndVideoCallWithSsrcZero, EndToEndVideoCallWithRtxSsrcZero, EndToEndVideoCallWithFlexfecSsrcZero, UnsignaledSsrcZeroTransitionsToSignaledSsrcZero, InactiveRemoteOfferWithSsrcDoesNotPlayOrDecodeMedia

## WPT, webrtc/

172 cases: 34 covered, 24 to be ported, 47 not ours, 67 about audio and video.

| Case | | |
|---|---|---|
| RTCConfiguration-iceServers.html | **to be ported** | a `PeerConfig` with a bad address of a server, or a TURN server without a password: the first step fails and says why |
| RTCConfiguration-iceTransportPolicy.html | covered | `UpstreamStatsTests.aRelayPolicyFindsNoCandidatesToOffer` |
| RTCConfiguration-validation.html | **to be ported** | the same |
| RTCDataChannel-GC.html | **to be ported** | the app forgets a channel; what it sent still goes out, and what arrives isn't lost |
| RTCDataChannel-bufferedAmount.html | **to be ported** | what `bufferedAmount` says after each `send`, of text and bytes, and after closing |
| RTCDataChannel-close.html | covered | `UpstreamChannelTests.closingAChannelClosesItOnTheOtherSide` |
| RTCDataChannel-iceRestart.html | covered | `UpstreamRenegotiationTests.aChannelIsUsableAfterARestart` |
| RTCDataChannel-id.html | covered | `UpstreamNegotiatedTests.announcedChannelsGetOtherIds` |
| RTCDataChannel-send-blob-order.html | **to be ported** | a large message of bytes between texts keeps its place, from a web page that sends blobs too |
| RTCDataChannel-send-close-array-buffer-negotiated.window.js | **to be ported** | a full buffer in a channel with an agreed id, closed at once |
| RTCDataChannel-send-close-array-buffer.window.js | covered | `UpstreamTests.deliversAFullBufferOfBytesOnClose` |
| RTCDataChannel-send-close-string-negotiated.window.js | **to be ported** | a full buffer in a channel with an agreed id, closed at once |
| RTCDataChannel-send-close-string.window.js | covered | `UpstreamTests.deliversAFullBufferOfTextOnClose` |
| RTCDataChannel-send.html | covered | `UpstreamTests.sendsDifferentTypesInOrder` |
| RTCDataChannelInit-maxPacketLifeTime-enforce-range.html | covered | unit test `aLabelAndAProtocolHaveAMaximum` |
| RTCDataChannelInit-maxRetransmits-enforce-range.html | covered | unit test `aLabelAndAProtocolHaveAMaximum` |
| RTCDtlsTransport-onerror.html | **to be ported** | an answer with a wrong fingerprint: no channel ever opens, and both sides have a `failure` |
| RTCDtlsTransport-state.html | **to be ported** | both sides close, whichever does first, and say why |
| RTCIceCandidate-constructor.html | covered | `UpstreamTrickleTests.candidatesSayWhereTheyBelong` |
| RTCIceTransport-peer-reflexive-remote.html | **to be ported** | one side gets no candidates at all, and connects where the other one finds it |
| RTCPeerConnection-GC.https.html | **to be ported** | the app forgets an open connection without closing it: messages still arrive, and `close()` isn't needed for them |
| RTCPeerConnection-SLD-SRD-timing.https.html | **to be ported** | steps of both sides at once, in any order, each answered |
| RTCPeerConnection-addIceCandidate-connectionSetup.html | covered | `UpstreamTrickleTests.candidatesOfOneSideAreEnough` |
| RTCPeerConnection-addIceCandidate-timing.https.html | **to be ported** | a candidate that comes while a description is being taken, before and after it |
| RTCPeerConnection-addIceCandidate.html | covered | `UpstreamTrickleTests.refusesBadCandidates` |
| RTCPeerConnection-addTcpIceCandidate.html | **to be ported** | TCP candidates, with a port and without, end nothing |
| RTCPeerConnection-canTrickleIceCandidates.html | covered | `TrickleTests.bothSidesTrickle` |
| RTCPeerConnection-candidate-in-sdp.https.html | **to be ported** | a candidate in an SDP of a later offer |
| RTCPeerConnection-connectionState.https.html | **to be ported** | `state` in order, on both sides, and `CLOSED` at once after `close()` |
| RTCPeerConnection-createAnswer.html | covered | `Loopback.carriesMessages` |
| RTCPeerConnection-createDataChannel.html | covered | `UpstreamChannelTests.theOtherSideGetsTheConfiguration` |
| RTCPeerConnection-createOffer.html | covered | `Loopback.carriesMessages` |
| RTCPeerConnection-description-candidate-replaced.https.html | **to be ported** | the offer after an ICE restart has only the new candidates |
| RTCPeerConnection-getStats.https.html | covered | `UpstreamStatsTests.statsWorkOnNewAndClosedConnections` |
| RTCPeerConnection-iceConnectionState-disconnected.https.html | **to be ported** | the other side goes away without a word, and this one notices |
| RTCPeerConnection-iceConnectionState.https.html | **to be ported** | `state` in order, on both sides, and `CLOSED` at once after `close()` |
| RTCPeerConnection-iceGatheringState.html | covered | `TrickleTests.bothSidesTrickle` |
| RTCPeerConnection-ondatachannel.html | covered | `UpstreamChannelTests.anIncomingChannelCanSendAtOnce` |
| RTCPeerConnection-onicecandidateerror.https.html | **to be ported** | a TURN server that refuses, that never answers, and that answers late |
| RTCPeerConnection-onnegotiationneeded.html | covered | unit test `offersComeWhenTheyAreNeeded` |
| RTCPeerConnection-operations.https.html | covered | page test “an ICE restart waits until the offer under way is answered” |
| RTCPeerConnection-perfect-negotiation-stress-glare-linear.https.html | **to be ported** | both sides offer over and over while channels are busy, in each role |
| RTCPeerConnection-perfect-negotiation-stress-glare.https.html | **to be ported** | both sides offer over and over while channels are busy, in each role |
| RTCPeerConnection-perfect-negotiation.https.html | covered | `UpstreamRenegotiationTests.offersMadeAtOnce` |
| RTCPeerConnection-restartIce-onnegotiationneeded.https.html | covered | `UpstreamRenegotiationTests.aRestartMakesFreshUfrags` |
| RTCPeerConnection-restartIce.https.html | covered | `UpstreamRenegotiationTests.aRestartMakesFreshUfrags` |
| RTCPeerConnection-setLocalDescription-answer.html | covered | `Loopback.carriesMessages` |
| RTCPeerConnection-setLocalDescription-offer.html | covered | `Loopback.carriesMessages` |
| RTCPeerConnection-setLocalDescription-rollback.html | covered | page test “when both sides offer, the one that offered first goes on” |
| RTCPeerConnection-setLocalDescription.html | covered | `Loopback.carriesMessages` |
| RTCPeerConnection-setRemoteDescription-answer.html | covered | `Loopback.refusesABadDescription` |
| RTCPeerConnection-setRemoteDescription-offer.html | covered | `Loopback.refusesABadDescription` |
| RTCPeerConnection-setRemoteDescription-rollback.html | covered | page test “when both sides offer, the one that offered first goes on” |
| RTCPeerConnection-setRemoteDescription.html | covered | `Loopback.refusesABadDescription` |
| RTCSctpTransport-events.html | **to be ported** | the main channel's `state` in order, with a late and with a missing answer |
| RTCSctpTransport-maxChannels.html | **to be ported** | more channels than SCTP has; each has to open or say why not |
| RTCSctpTransport-maxMessageSize.html | covered | `UpstreamTests.followsTheOtherSidesMaximum` |
| no-media-call.html | covered | `Loopback.carriesMessages` |

Not ours:

- **The API can't do it: `PeerConfig` has no certificates, bundle policy, RTCP policy or pool** RTCCertificate-postMessage-to-workers.https.html, RTCCertificate-postMessage.html, RTCCertificate.html, RTCConfiguration-bundlePolicy.html, RTCConfiguration-certificates.html, RTCConfiguration-iceCandidatePoolSize.html, RTCConfiguration-rtcpMuxPolicy.html, RTCDtlsTransport-getRemoteCertificates.html, RTCDtlsTransport-getRemoteCertificates.https.html, RTCPeerConnection-generateCertificate.html
- **JavaScript only: objects and events of the browser's API that an app of this library never sees** RTCDataChannel-binaryType.window.js, RTCDataChannel-worker-GC.html, RTCDataChannelEvent-constructor.html, RTCError.html, RTCIceCandidatePair.https.html, RTCIceConnectionState-candidate-pair.https.html, RTCIceTransport.html, RTCPeerConnection-certificateStats.https.html, RTCPeerConnection-constructor.html, RTCPeerConnection-description-attributes-timing.https.html, RTCPeerConnection-explicit-rollback-iceGatheringState.html, RTCPeerConnection-getStats-timestamp.https.html, RTCPeerConnection-mandatory-getStats.https.html, RTCPeerConnection-onsignalingstatechanged.https.html, RTCPeerConnection-setLocalDescription-parameterless.https.html, RTCPeerConnection-transport-stats.https.html, RTCPeerConnectionIceErrorEvent.html, RTCPeerConnectionIceEvent-constructor.html, RTCSctpTransport-constructor.html, RollbackEvents.https.html, getstats.html, idlharness.https.window.js, toJSON.html, transfer-datachannel.html
- **JavaScript only: an app of this library has no blobs** RTCDataChannel-send-close-blob-negotiated.window.js, RTCDataChannel-send-close-blob.window.js
- **JavaScript only: what browsers no longer have, and WPT's own helpers** RTCPeerConnection-helper-test.html, historical.html
- **Gone from browsers: Plan B and the old stats** RTCPeerConnection-plan-b-is-not-supported.html
- **The API can't do it: it has no provisional answers** RTCPeerConnection-pranswer-description-types.html, RTCPeerConnection-setLocalDescription-pranswer-parameterless.html, RTCPeerConnection-setLocalDescription-pranswer.html, RTCPeerConnection-setRemoteDescription-pranswer.html
- **JavaScript only: going back and forth between pages, which the library's page never does** back-forward-cache-with-closed-webrtc-connection-ccns.https.tentative.window.js, back-forward-cache-with-closed-webrtc-connection.https.window.js, back-forward-cache-with-open-webrtc-connection-ccns.https.tentative.window.js, back-forward-cache-with-open-webrtc-connection.https.window.js

About audio and video, see [media.md](media.md): RTCDTMFSender-insertDTMF.https.html, RTCDTMFSender-ontonechange-long.https.html, RTCDTMFSender-ontonechange.https.html, RTCPeerConnection-add-track-no-deadlock.https.html, RTCPeerConnection-addTrack.https.html, RTCPeerConnection-addTransceiver-renegotiation.https.html, RTCPeerConnection-addTransceiver.https.html, RTCPeerConnection-capture-video.https.html, RTCPeerConnection-getTransceivers.html, RTCPeerConnection-ontrack.https.html, RTCPeerConnection-relay-canvas.https.html, RTCPeerConnection-remote-track-currentTime.https.html, RTCPeerConnection-remote-track-mute.https.html, RTCPeerConnection-remote-track-properties.https.html, RTCPeerConnection-remote-track-unmute-after-rollback.https.html, RTCPeerConnection-removeTrack.https.html, RTCPeerConnection-setDescription-transceiver.html, RTCPeerConnection-setRemoteDescription-nomsid.html, RTCPeerConnection-setRemoteDescription-replaceTrack.https.html, RTCPeerConnection-setRemoteDescription-simulcast.https.html, RTCPeerConnection-setRemoteDescription-tracks.https.html, RTCPeerConnection-transceivers.https.html, RTCPeerConnection-video-element-loadedmetadata-event.html, RTCPeerConnection-videoDetectorTest.html, RTCRtpEncodingParameters-codec-opus-stereo.https.html, RTCRtpParameters-codec.html, RTCRtpParameters-codecs.html, RTCRtpParameters-encodings.html, RTCRtpParameters-headerExtensions.html, RTCRtpParameters-maxFramerate.html, RTCRtpParameters-rtcp.html, RTCRtpParameters-transactionId.html, RTCRtpReceiver-audio-jitterBufferTarget-stats.https.html, RTCRtpReceiver-getCapabilities.html, RTCRtpReceiver-getContributingSources.https.html, RTCRtpReceiver-getParameters.html, RTCRtpReceiver-getStats.https.html, RTCRtpReceiver-getSynchronizationSources.https.html, RTCRtpReceiver-jitterBufferTarget.html, RTCRtpReceiver-track-settings.tentative.html, RTCRtpReceiver-video-anyCodec.html, RTCRtpReceiver-video-jitterBufferTarget-stats.html, RTCRtpReceiver.https.html, RTCRtpSender-encode-same-track-twice.https.html, RTCRtpSender-getCapabilities.html, RTCRtpSender-getParameters.html, RTCRtpSender-getStats.https.html, RTCRtpSender-maxFramerate.https.html, RTCRtpSender-replaceTrack.https.html, RTCRtpSender-setParameters.html, RTCRtpSender-setStreams.https.html, RTCRtpSender-transport.https.html, RTCRtpSender.https.html, RTCRtpTransceiver-direction.html, RTCRtpTransceiver-setCodecPreferences.html, RTCRtpTransceiver-stop.html, RTCRtpTransceiver-stopping.https.html, RTCRtpTransceiver.https.html, RTCTrackEvent-constructor.html, RTCTrackEvent-fire.html, outbound-rtp-encoding-index.https.html, promises-call.html, receiver-track-live.https.html, recvonly-transceiver-can-become-sendrecv.https.html, rtp-stats-lifetime.https.html, simplecall-no-ssrcs.https.html, simplecall.https.html

## WPT, webrtc/protocol, webrtc/legacy and webrtc/simulcast

66 cases: 6 covered, 8 to be ported, 12 not ours, 40 about audio and video.

| Case | | |
|---|---|---|
| protocol/candidate-exchange.https.html | covered | `UpstreamTrickleTests.candidatesOfOneSideAreEnough` |
| protocol/dtls-close.html | **to be ported** | both sides close, whichever does first, and say why |
| protocol/dtls-fingerprint-validation.html | **to be ported** | an answer with a wrong fingerprint: no channel ever opens, and both sides have a `failure` |
| protocol/dtls-setup.https.html | **to be ported** | the main channel is known by its id, which depends on the role |
| protocol/fingerprint-change-requires-ice-restart.html | covered | page test “what is out of date or of another connection is refused, and changes nothing” |
| protocol/handover-datachannel.html | covered | page test “what is out of date or of another connection is refused, and changes nothing” |
| protocol/handover-failure.html | covered | page test “what is out of date or of another connection is refused, and changes nothing” |
| protocol/handover-torture.html | covered | page test “what is out of date or of another connection is refused, and changes nothing” |
| protocol/handover.html | covered | page test “what is out of date or of another connection is refused, and changes nothing” |
| protocol/ice-state.https.html | **to be ported** | a link that never comes up closes both sides with a `failure`, in WebRTC's time |
| protocol/ice-ufragpwd.html | **to be ported** | an SDP with characters in `a=ice-ufrag` and `a=ice-pwd` that can't be there is refused |
| protocol/missing-fields.html | **to be ported** | an offer and an answer without `a=mid`, with channels only |
| protocol/unknown-media-types-negotiation.html | **to be ported** | an offer with a line of a kind nobody knows, next to that for channels, first and later |
| protocol/unknown-mediatypes.html | **to be ported** | an offer with a line of a kind nobody knows, next to that for channels, first and later |

Not ours:

- **Gone from browsers, or going: old forms of the API** legacy/RTCPeerConnection-createOffer-offerToReceive.optional.html, legacy/RTCRtpTransceiver-with-OfferToReceive-options.optional.https.html, legacy/munge-dont.html, legacy/onaddstream.https.html, legacy/simplecall_callbacks.optional.https.html
- **Inside the web view: how lines share a link. The API has no bundle policy.** protocol/bundle.https.html, protocol/pt-no-bundle.html
- **Inside the web view: its keys and ciphers** protocol/crypto-suite.https.html, protocol/dtls-certificates.html, protocol/sdes-dont-dont-dont.html
- **Inside the web view: how it writes its SDP** protocol/sctp-format.html
- **The API can't do it: an app can't take an SDP apart for two connections** protocol/split.https.html

About audio and video, see [media.md](media.md): protocol/RTCPeerConnection-payloadTypes.html, protocol/additional-codecs.html, protocol/av1-profile-asymmetry.https.html, protocol/codecs-filtered-by-direction.https.html, protocol/codecs-subsequent-offer.https.html, protocol/direction.html, protocol/h264-fmtp-modifies-level.https.html, protocol/h264-profile-levels.https.html, protocol/h264-unidirectional-codec-offer.https.html, protocol/h265-level-id.https.html, protocol/h265-loopback.https.html, protocol/handover-media.html, protocol/jsep-initial-offer.https.html, protocol/msid-generate.html, protocol/msid-parse.html, protocol/rtp-clockrate.html, protocol/rtp-demuxing.html, protocol/rtp-extension-support.html, protocol/rtp-headerextensions.html, protocol/rtp-payloadtypes.html, protocol/rtx-codecs.https.html, protocol/simulcast-answer.html, protocol/simulcast-offer.html, protocol/transceiver-direction-match.html, protocol/transceiver-mline-recycling.html, protocol/video-codecs.https.html, protocol/vp8-fmtp.html, simulcast/av1.https.html, simulcast/basic.https.html, simulcast/getStats.https.html, simulcast/h264.https.html, simulcast/negotiation-encodings.https.html, simulcast/rid-manipulation.html, simulcast/screenshare.https.html, simulcast/setParameters-active.https.html, simulcast/setParameters-encodings.https.html, simulcast/setParameters-maxFramerate.https.html, simulcast/vp8.https.html, simulcast/vp9-scalability-mode.https.html, simulcast/vp9.https.html
