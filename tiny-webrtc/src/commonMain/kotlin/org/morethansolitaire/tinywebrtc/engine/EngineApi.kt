package org.morethansolitaire.tinywebrtc.engine

/**
 * Marks the engine: WebRTC close to how the web has it, for an app that makes offers and answers by itself, has several lines of audio and video, or one track in several connections. It has
 * far more to get wrong than `TinyWebRtc`, which most apps should use, and any version of this library can change it. Java shows no warning for it.
 */
@RequiresOptIn("The engine can change with any version of tiny-webrtc. Most apps should use TinyWebRtc instead.")
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION, AnnotationTarget.PROPERTY, AnnotationTarget.TYPEALIAS)
public annotation class EngineApi
