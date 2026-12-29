package org.morethansolitaire.tinywebrtc.engine

/** The scripts for what shows a track in a page of its own, which the app calls by a number that no other one of its views has */
internal object Views {
    /** Adds a view of [feed], which goes on if it [isOn], and mirrored if it [isMirrored]; what doesn't fit is cut off, unless it's to be there [as a whole][isWhole]. The [rest] has that CSS color; if it's empty, it's transparent, but black in Chrome 90 to 94. */
    fun add(number: Int, feed: String, isOn: Boolean, isMirrored: Boolean, isWhole: Boolean, rest: String = "") =
        "newView($number, ${FactoryPage.quote(feed)}, $isOn, $isMirrored, $isWhole, '$rest')"

    /** Opens the page of a view that was [added][add] at once, as this has to wait for others and the view would miss what it's told meanwhile */
    fun open(number: Int) = "openView($number)"

    /** Has the page tell the size of [feed], once it has a picture and whenever it changes, which nobody sees */
    fun watch(number: Int, feed: String) = "watchSize($number, ${FactoryPage.quote(feed)})"

    /** Has it show [feed] instead, or go on with it */
    fun turn(number: Int, feed: String) = "turnView($number, ${FactoryPage.quote(feed)})"

    /** Has the picture go on, or stand still */
    fun play(number: Int, isOn: Boolean) = "playView($number, $isOn)"

    /** Mirrors the picture, or doesn't any more */
    fun mirror(number: Int, isMirrored: Boolean) = "dressView($number, $isMirrored)"

    /** Has the picture be there as a whole, or fill the view, which cuts off what doesn't fit */
    fun fit(number: Int, isWhole: Boolean) = "fitView($number, $isWhole)"

    /** Takes the picture away until there's another one */
    fun clear(number: Int) = "clearView($number)"

    /** Ends it */
    fun close(number: Int) = "closeView($number)"
}
