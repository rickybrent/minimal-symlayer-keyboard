package io.github.rickybrent.minimal_symlayer_keyboard

import android.view.inputmethod.InputConnection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

/**
 * A tiny in-memory editor that behaves like an EditText for the InputConnection calls the
 * composer makes (commitText, setComposingText, finishComposingText, getTextBeforeCursor).
 */
class FakeEditor {
	val text = StringBuilder()
	var cursor = 0
	private var compStart = -1
	private var compEnd = -1

	private fun replace(t: String, composing: Boolean) {
		val start = if (compStart >= 0) compStart else cursor
		val end = if (compStart >= 0) compEnd else cursor
		text.replace(start, end, t)
		cursor = start + t.length
		if (composing) { compStart = start; compEnd = cursor } else { compStart = -1; compEnd = -1 }
	}

	/** Simulate the app clearing the field (e.g. after tapping an on-screen Send button). */
	fun clearByApp() { text.setLength(0); cursor = 0; compStart = -1; compEnd = -1 }

	/** Simulate the user tapping elsewhere: cursor moves, composing span is dropped. */
	fun moveCursor(pos: Int) { cursor = pos; compStart = -1; compEnd = -1 }

	val ic: InputConnection = Proxy.newProxyInstance(
		InputConnection::class.java.classLoader,
		arrayOf(InputConnection::class.java)
	) { _, m, args ->
		when (m.name) {
			"commitText" -> { replace(args[0].toString(), false); true }
			"setComposingText" -> { replace(args[0].toString(), true); true }
			"finishComposingText" -> { compStart = -1; compEnd = -1; true }
			"getTextBeforeCursor" -> text.substring(maxOf(0, cursor - (args[0] as Int)), cursor)
			"getSelectedText" -> null
			else -> if (m.returnType == java.lang.Boolean.TYPE) true else null
		}
	} as InputConnection

	override fun toString() = text.toString()
}

class HangulComposerTest {
	/** Type Latin keys; '<' is Backspace, ' ' is Space. */
	private fun type(keys: String, editor: FakeEditor = FakeEditor(), composer: HangulComposer = HangulComposer()): String {
		for (k in keys) {
			when (k) {
				'<' -> if (!composer.backspace(editor.ic)) {
					if (editor.cursor > 0) { editor.text.deleteCharAt(editor.cursor - 1); editor.cursor-- }
				}
				' ' -> composer.handleSpaceOrEnter(editor.ic, " ")
				else -> composer.inputLatinChar(k, editor.ic)
			}
		}
		return editor.toString()
	}

	@Test fun basicWords() {
		assertEquals("안녕하세요", type("dkssudgktpdy"))
		assertEquals("한글", type("gksrmf"))
		assertEquals("사랑해", type("tkfkdgo"))
		assertEquals("있다", type("dlTek"))
		assertEquals("와원", type("dhkdnjs"))
		assertEquals("안녕 하세요", type("dkssud gktpdy"))
	}

	@Test fun finalConsonantMovesToNextSyllable() {
		assertEquals("가가", type("rkrk"))
		assertEquals("달가", type("ekfrk"))
		assertEquals("닭", type("ekfr"))
		assertEquals("업서", type("djqtj"))
		assertEquals("없어", type("djqtdj"))
	}

	@Test fun autoCapitalizedOrShiftedKeysStillMapToHangul() {
		// Upper-case letters without a shifted jamo must behave like lower case
		assertEquals("아", type("dK"))
		assertEquals("안", type("DKS"))
		// Shifted keys with a double form
		assertEquals("까", type("Rk"))
		assertEquals("빠", type("Qk"))
		assertEquals("얘", type("dO"))
	}

	@Test fun repeatedConsonantsDoNotMergeIntoDoubles() {
		assertEquals("ㄱㄱ", type("rr"))
		assertEquals("ㅂㅂ", type("qq"))
		assertEquals("ㄷㄷ", type("ee"))
		assertEquals("ㅅㅅ", type("tt"))
		assertEquals("ㅋㅋㅋ", type("zzz"))
	}

	@Test fun tensedConsonantsAreNeverFinals() {
		assertEquals("가ㄸ", type("rkE"))
		assertEquals("가따", type("rkEk"))
		assertEquals("아빠", type("dkQk"))
		assertEquals("가짜", type("rkWk"))
		// ㄲ and ㅆ can be finals
		assertEquals("갂", type("rkR"))
		assertEquals("갔", type("rkT"))
	}

	@Test fun backspaceRemovesOneJamoAtATime() {
		assertEquals("갈", type("rkfr<"))
		assertEquals("가", type("rkfr<<"))
		assertEquals("ㄱ", type("rkfr<<<"))
		assertEquals("", type("rkfr<<<<"))
		assertEquals("오", type("dhk<"))
		// Backspace after the composition is done deletes committed text normally
		assertEquals("가", type("rksk<<"))
		assertEquals("", type("rksk<<<"))
	}

	@Test fun punctuationCommitsAndPassesThrough() {
		assertEquals("가.", type("rk."))
		assertEquals("가,나", type("rk,sk"))
	}

	@Test fun staleCompositionIsDroppedWhenAppClearsField() {
		val editor = FakeEditor()
		val composer = HangulComposer()
		type("g", editor, composer)           // ㅎ composing
		editor.clearByApp()                    // e.g. on-screen Send button
		assertTrue(composer.syncWithEditor(editor.ic, strict = true))
		type("k", editor, composer)
		assertEquals("ㅏ", editor.toString())
	}

	@Test fun staleCompositionIsDroppedWhenCursorMoves() {
		val editor = FakeEditor()
		val composer = HangulComposer()
		type("dkssud gk", editor, composer)    // "안녕 하" with 하 composing
		editor.moveCursor(2)                   // tap between 안녕
		assertTrue(composer.syncWithEditor(editor.ic, strict = false))
		type("s", editor, composer)
		assertEquals("안녕ㄴ 하", editor.toString())
	}

	@Test fun syncKeepsStateWhenEditorMatches() {
		val editor = FakeEditor()
		val composer = HangulComposer()
		type("gk", editor, composer)
		assertFalse(composer.syncWithEditor(editor.ic, strict = true))
		type("s", editor, composer)
		assertEquals("한", editor.toString())
	}
}
