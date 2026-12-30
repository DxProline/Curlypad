package com.dxproline.editor.utils

/** True for one object, not only for equal texts. It says at once whether a long text has changed, comparing all of it would take too long. */
@Suppress("StringReferentialEquality")
internal fun sameObject(one: String?, other: String?) = one === other
