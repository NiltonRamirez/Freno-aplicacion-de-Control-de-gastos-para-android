package co.freno.core

import kotlin.test.Test
import kotlin.test.assertEquals

class MoneyTest {
    @Test fun formateaPesosConPuntos() {
        assertEquals("$ 515.000", Money.format(515_000))
        assertEquals("$ 4.500.000", Money.format(4_500_000))
        assertEquals("$ 0", Money.format(0))
    }

    @Test fun formateaNegativos() {
        assertEquals("-$ 515.000", Money.format(-515_000))
    }

    @Test fun redondeaAPesosEnteros() {
        assertEquals(1001L, Money.round(1000.5))
        assertEquals(1000L, Money.round(1000.49))
    }
}
