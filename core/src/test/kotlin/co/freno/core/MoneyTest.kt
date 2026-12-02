package co.freno.core

import kotlin.test.Test
import kotlin.test.assertEquals

class MoneyTest {
    @Test fun formateaPesosConPuntos() {
        assertEquals("$ 675.968", Money.format(675_968))
        assertEquals("$ 8.100.000", Money.format(8_100_000))
        assertEquals("$ 0", Money.format(0))
    }

    @Test fun formateaNegativos() {
        assertEquals("-$ 675.968", Money.format(-675_968))
    }

    @Test fun redondeaAPesosEnteros() {
        assertEquals(1001L, Money.round(1000.5))
        assertEquals(1000L, Money.round(1000.49))
    }
}
