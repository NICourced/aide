package dev.aide.fixtures

/**
 * Детерминированный генератор псевдослучайных чисел на чистой арифметике Long.
 *
 * Используется xorshift64* — алгоритм с фиксированной формулой, в отличие от
 * kotlin.Random, поведение которого не специфицировано и менялось между версиями.
 * Побайтовая воспроизводимость фикстур этапа зависит именно от этого генератора.
 */
class StagePrng(seed: Long) {

    init {
        require(seed != 0L) { "seed для StagePrng не может быть 0: xorshift64* застрянет в нуле" }
    }

    private var state: Long = seed

    /** Возвращает следующее 64-битное значение и продвигает состояние. */
    fun nextLong(): Long {
        var x = state
        x = x xor (x shl SHIFT_LEFT)
        x = x xor (x ushr SHIFT_RIGHT)
        x = x xor (x shl SHIFT_LEFT_2)
        state = x
        return x * MULTIPLIER
    }

    /** Следующее неотрицательное число в диапазоне [0, bound). */
    fun nextInt(bound: Int): Int {
        require(bound > 0) { "bound must be positive" }
        return (nextLong().and(Long.MAX_VALUE) % bound).toInt()
    }

    /** Строка из [length] шестнадцатеричных символов. */
    fun nextHex(length: Int): String = buildString(length) {
        repeat(length) {
            append(HEX[(nextLong().and(Long.MAX_VALUE) % HEX.length).toInt()])
        }
    }

    private companion object {
        const val SHIFT_LEFT = 12
        const val SHIFT_RIGHT = 25
        const val SHIFT_LEFT_2 = 27
        const val MULTIPLIER = 2685821657736338717L
        const val HEX = "0123456789abcdef"
    }
}
