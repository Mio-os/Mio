package org.intellij.markdown.lexer

import org.intellij.markdown.IElementType

interface GeneratedLexer {

    val tokenStart: Int

    val tokenEnd: Int
    fun reset(buffer: CharSequence, start: Int, end: Int, initialState: Int)

    fun advance(): IElementType?

    val state: Int
}


fun <E> ArrayList<E>.push(e: E) {
    add(e)
}

// [MineChat patch] removeLast() 在 API 35 才是平台方法（Java 21 SequencedCollection），minSdk 26 会 NoSuchMethodError
fun <E> ArrayList<E>.pop(): E = removeAt(size - 1)
