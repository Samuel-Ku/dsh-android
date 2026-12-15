package com.dshandroid.app.ui

/**
 * Message-resolution seam for controllers (Step S7 follow-up): controllers
 * produce user-visible status/error strings, but state must stay plain
 * `String` for the existing UI. Production wiring resolves ids via
 * `Context.getString` (current locale at set-time); unit tests inject a
 * fake provider with EN templates. Host exception text passed as args
 * stays verbatim (it comes from the gateway/host, not the client).
 */
class MessageLocalizer(
    private val provider: (Int, Array<out Any>) -> String,
) {
    operator fun invoke(id: Int, vararg args: Any): String = provider(id, args)
}
