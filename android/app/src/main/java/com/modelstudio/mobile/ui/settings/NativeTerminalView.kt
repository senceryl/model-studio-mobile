package com.modelstudio.mobile.ui.settings

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.InputType
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import com.modelstudio.mobile.runtime.PtySession
import com.modelstudio.mobile.terminal.Ink
import kotlin.math.ceil

internal class NativeTerminalView(context: Context, private val session: PtySession) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
        textSize = 14f * resources.displayMetrics.density * resources.configuration.fontScale.coerceIn(.85f, 1.5f)
    }
    private val cellWidth = paint.measureText("M").coerceAtLeast(1f)
    private val lineHeight = ceil(paint.fontSpacing * 1.12f)
    private var offset = 0
    private var remainder = 0f
    private var composing = ""
    private val repaint: () -> Unit = { postInvalidateOnAnimation() }
    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean = true
        override fun onSingleTapUp(e: MotionEvent) = performClick()
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
            remainder -= distanceY
            val lines = (remainder / lineHeight).toInt()
            remainder -= lines * lineHeight
            offset = (offset + lines).coerceIn(0, 2000)
            postInvalidateOnAnimation()
            return true
        }
    })

    init {
        addOnAttachStateChangeListener(object : OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { session.watch(repaint); requestFocus() }
            override fun onViewDetachedFromWindow(v: View) { session.unwatch(repaint) }
        })
        isFocusable = true
        isFocusableInTouchMode = true
        importantForAutofill = IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        setBackgroundColor(Ink().background or OPAQUE)
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = "android.widget.EditText"
        info.isEditable = true
        info.text = session.terminal.snapshot(offset).text()
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK)
    }

    override fun onTouchEvent(event: MotionEvent) = gestures.onTouchEvent(event)
    override fun performClick(): Boolean {
        super.performClick()
        requestFocus()
        context.getSystemService(InputMethodManager::class.java)?.showSoftInput(this, 0)
        return true
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0) session.resize((h / lineHeight).toInt().coerceIn(1, 160), (w / cellWidth).toInt().coerceIn(2, 320))
    }

    override fun onDraw(canvas: Canvas) {
        val frame = session.terminal.snapshot(offset)
        offset = minOf(frame.history, offset)
        frame.lines.forEachIndexed { y, row ->
            val top = y * lineHeight
            row.forEachIndexed { x, cell ->
                val caret = frame.caretRow == y && frame.caretColumn == x
                val left = x * cellWidth
                val ink = cell.ink
                val inverse = ink.inverse xor caret
                val background = if (inverse) ink.foreground else ink.background
                if (background != DEFAULT_BACKGROUND) {
                    paint.color = background or OPAQUE
                    canvas.drawRect(left, top, left + cellWidth, top + lineHeight, paint)
                }
                val glyph = if (caret && composing.isNotEmpty()) composing else cell.text
                if (glyph.isNotBlank()) {
                    paint.color = (if (inverse) ink.background else ink.foreground) or OPAQUE
                    paint.isFakeBoldText = ink.bold
                    paint.isUnderlineText = ink.underline || (caret && composing.isNotEmpty())
                    canvas.drawText(glyph, left, top - paint.ascent(), paint)
                }
            }
        }
    }

    private fun send(value: String): Boolean {
        composing = ""
        offset = 0
        invalidate()
        if (value.isNotEmpty()) session.input(value)
        return true
    }

    override fun onCheckIsTextEditor() = true
    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection {
        outAttrs.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        outAttrs.imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI or
            EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or EditorInfo.IME_FLAG_NO_FULLSCREEN
        return object : BaseInputConnection(this, false) {
            override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
                val value = text?.toString().orEmpty()
                if (value.length <= 1) return send(if (value == "\n") "\r" else value)
                val safe = value.take(65536).replace("\u001b", "").replace("\u0000", "")
                return send(if (session.terminal.bracketedPaste) "\u001b[200~$safe\u001b[201~" else safe.replace(Regex("[\\r\\n]+"), " "))
            }
            override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean {
                composing = text?.toString().orEmpty().take(256)
                invalidate()
                return true
            }
            override fun finishComposingText() = if (composing.isNotEmpty()) send(composing) else true
            override fun deleteSurroundingText(beforeLength: Int, afterLength: Int) =
                send("\u007f".repeat(beforeLength.coerceIn(0, 256)) + "\u001b[3~".repeat(afterLength.coerceIn(0, 256)))
            override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int) =
                deleteSurroundingText(beforeLength, afterLength)
            override fun performEditorAction(actionCode: Int) = send(composing + "\r")
            override fun sendKeyEvent(event: KeyEvent) = if (event.action == KeyEvent.ACTION_DOWN) onKeyDown(event.keyCode, event) else true
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val key = terminalKey(event, session.terminal.applicationCursor) ?: return super.onKeyDown(keyCode, event)
        return send(if (key == "\r") composing + key else key)
    }

    private companion object {
        const val OPAQUE = -0x1000000
        val DEFAULT_BACKGROUND = Ink().background
    }
}

internal fun terminalKey(event: KeyEvent, application: Boolean): String? {
    val cursor = if (application) "\u001bO" else "\u001b["
    val key = event.keyCode
    if (event.isCtrlPressed && key in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z) {
        return (key - KeyEvent.KEYCODE_A + 1).toChar().toString()
    }
    val direction = when (key) {
        KeyEvent.KEYCODE_DPAD_UP -> "A"
        KeyEvent.KEYCODE_DPAD_DOWN -> "B"
        KeyEvent.KEYCODE_DPAD_RIGHT -> "C"
        KeyEvent.KEYCODE_DPAD_LEFT -> "D"
        KeyEvent.KEYCODE_MOVE_HOME -> "H"
        KeyEvent.KEYCODE_MOVE_END -> "F"
        else -> null
    }
    return if (direction != null) cursor + direction else editingKey(event)
}

private fun editingKey(event: KeyEvent): String? {
    return when (event.keyCode) {
        KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> "\r"
        KeyEvent.KEYCODE_TAB -> if (event.isShiftPressed) "\u001b[Z" else "\t"
        KeyEvent.KEYCODE_ESCAPE -> "\u001b"
        KeyEvent.KEYCODE_DEL -> "\u007f"
        KeyEvent.KEYCODE_FORWARD_DEL -> "\u001b[3~"
        KeyEvent.KEYCODE_PAGE_UP -> "\u001b[5~"
        KeyEvent.KEYCODE_PAGE_DOWN -> "\u001b[6~"
        else -> event.unicodeChar.takeIf { it in 32..0x10ffff }?.let { String(Character.toChars(it)) }
    }
}
