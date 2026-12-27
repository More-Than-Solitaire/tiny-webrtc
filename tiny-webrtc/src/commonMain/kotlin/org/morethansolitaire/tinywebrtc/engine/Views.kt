package org.morethansolitaire.tinywebrtc.engine

import kotlin.jvm.JvmOverloads
import kotlin.jvm.JvmStatic

/** The scripts for what shows a track in a page of its own, which the app calls by a number that no other one of its views has */
internal object Views {
    /** Opens a page that shows [feed], which goes on if it [isOn], and mirrored if it [isMirrored]; what doesn't fit is cut off, unless it's to be there [as a whole][isWhole] */
    @JvmStatic
    @JvmOverloads
    fun open(number: Int, feed: String, isOn: Boolean, isMirrored: Boolean, isWhole: Boolean = false) =
        "openView($number, ${FactoryPage.quote(feed)}, $isOn, $isMirrored, $isWhole)"

    /** Has the page tell the size of [feed], once it has a picture and whenever it changes, which nobody sees */
    fun watch(number: Int, feed: String) = "watchSize($number, ${FactoryPage.quote(feed)})"

    /** Has it show [feed] instead, or go on with it */
    @JvmStatic
    fun turn(number: Int, feed: String) = "turnView($number, ${FactoryPage.quote(feed)})"

    /** Has the picture go on, or stand still */
    @JvmStatic
    fun play(number: Int, isOn: Boolean) = "playView($number, $isOn)"

    /** Mirrors the picture, or doesn't any more */
    @JvmStatic
    fun mirror(number: Int, isMirrored: Boolean) = "dressView($number, $isMirrored)"

    /** Takes the picture away until there's another one */
    @JvmStatic
    fun clear(number: Int) = "clearView($number)"

    /** Ends it */
    @JvmStatic
    fun close(number: Int) = "closeView($number)"
}
