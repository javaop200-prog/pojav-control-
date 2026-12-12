package com.mcpe.overlay

import android.graphics.RectF
import android.view.KeyEvent
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

const val MOUSE_L = -1
const val MOUSE_R = -2
const val LOOK = -3

val json = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true }

/** One on-screen control. Position is a screen fraction (resolution independent); size is in dp. */
@Serializable
data class ButtonSpec(
    val id: String = java.util.UUID.randomUUID().toString(),
    var label: String = "",
    var code: Int = KeyEvent.KEYCODE_X,   // Android keycode, or MOUSE_L / MOUSE_R / LOOK
    var xf: Float = 0.4f,
    var yf: Float = 0.4f,
    var w: Float = 56f,
    var h: Float = 56f,
    var radius: Float = 10f,
    var alpha: Float = 0.45f,
    var stroke: Float = 1.5f,
    var toggle: Boolean = false,
    var slide: Boolean = false,
    var group: String? = null,            // buttons sharing a group live in one window so fingers can slide across them
)

@Serializable
data class Profile(var name: String, val buttons: MutableList<ButtonSpec> = mutableListOf())

@Serializable
data class Tuning(
    var lookSens: Float = 1f,
    var xMul: Float = 1f,
    var yMul: Float = 1f,
    var cursorSpeed: Float = 1.5f,
    var cursorSizeDp: Float = 24f,
    var swipeThresholdDp: Float = 8f,
    var gridDp: Int = 8,
    var snap: Boolean = true,
    var hudVisible: Boolean = true,
)

@Serializable
data class AppState(
    val profiles: MutableList<Profile> = mutableListOf(),
    var active: Int = 0,
    val tuning: Tuning = Tuning(),
)

fun AppState.toJson(): String = json.encodeToString(AppState.serializer(), this)
fun parseState(s: String): AppState = json.decodeFromString(AppState.serializer(), s)
fun AppState.mutate(block: AppState.() -> Unit): AppState = parseState(toJson()).apply(block)
fun Profile.toJson(): String = json.encodeToString(Profile.serializer(), this)
fun parseProfile(s: String): Profile = json.decodeFromString(Profile.serializer(), s)

fun ButtonSpec.rect(sw: Int, sh: Int, d: Float) = RectF(xf * sw, yf * sh, xf * sw + w * d, yf * sh + h * d)

fun keyName(code: Int): String = when (code) {
    MOUSE_L -> "LMB"
    MOUSE_R -> "RMB"
    LOOK -> "LOOK"
    else -> KeyEvent.keyCodeToString(code).removePrefix("KEYCODE_")
}

fun keyCodeFor(name: String): Int? = when (val n = name.trim().uppercase()) {
    "LMB" -> MOUSE_L
    "RMB" -> MOUSE_R
    "LOOK" -> LOOK
    "SPACE" -> KeyEvent.KEYCODE_SPACE
    "SHIFT" -> KeyEvent.KEYCODE_SHIFT_LEFT
    "CTRL" -> KeyEvent.KEYCODE_CTRL_LEFT
    "ALT" -> KeyEvent.KEYCODE_ALT_LEFT
    "ESC" -> KeyEvent.KEYCODE_ESCAPE
    "" -> null
    else -> KeyEvent.keyCodeFromString("KEYCODE_$n").takeIf { it != KeyEvent.KEYCODE_UNKNOWN }
}

object Defaults {
    private fun key(
        label: String, code: Int, x: Float, y: Float, w: Float = 56f, h: Float = 56f,
        group: String? = null, slide: Boolean = false, toggle: Boolean = false,
    ) = ButtonSpec(label = label, code = code, xf = x, yf = y, w = w, h = h, group = group, slide = slide, toggle = toggle)

    fun layout(name: String, chat: Boolean = false): Profile {
        val b = mutableListOf(
            ButtonSpec(label = "LOOK", code = LOOK, xf = 0.55f, yf = 0.12f, w = 240f, h = 150f, alpha = 0.12f, radius = 16f),
            key("W", KeyEvent.KEYCODE_W, 0.115f, 0.50f),
            key("A", KeyEvent.KEYCODE_A, 0.04f, 0.67f),
            key("S", KeyEvent.KEYCODE_S, 0.115f, 0.67f),
            key("D", KeyEvent.KEYCODE_D, 0.19f, 0.67f),
            key("SNEAK", KeyEvent.KEYCODE_SHIFT_LEFT, 0.04f, 0.50f),
            key("SPRINT", KeyEvent.KEYCODE_CTRL_LEFT, 0.19f, 0.50f, toggle = true),
            key("SPACE", KeyEvent.KEYCODE_SPACE, 0.84f, 0.72f, 72f, 56f),
            key("LMB", MOUSE_L, 0.80f, 0.55f, 64f, 64f),
            key("RMB", MOUSE_R, 0.89f, 0.55f, 64f, 64f),
            key("ESC", KeyEvent.KEYCODE_ESCAPE, 0.03f, 0.04f, 48f, 40f),
            key("F5", KeyEvent.KEYCODE_F5, 0.10f, 0.04f, 48f, 40f),
            key("E", KeyEvent.KEYCODE_E, 0.47f, 0.04f, 48f, 40f),
            key("Q", KeyEvent.KEYCODE_Q, 0.54f, 0.04f, 48f, 40f),
        )
        if (chat) b += key("T", KeyEvent.KEYCODE_T, 0.40f, 0.04f, 48f, 40f)
        for (i in 1..9) b += key("$i", KeyEvent.KEYCODE_1 + i - 1, 0.30f + (i - 1) * 0.045f, 0.86f, 34f, 38f, group = "hotbar", slide = true)
        return Profile(name, b)
    }

    fun state() = AppState(mutableListOf(layout("PvP"), layout("Survival", chat = true)))
}
