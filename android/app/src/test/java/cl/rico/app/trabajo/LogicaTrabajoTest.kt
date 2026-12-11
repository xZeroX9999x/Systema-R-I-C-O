package cl.rico.app.trabajo

import cl.rico.app.datos.AlertaBot
import cl.rico.app.datos.AlertaStopsAvisada
import cl.rico.app.datos.DecisionActivo
import cl.rico.app.datos.DecisionBot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant

class LogicaTrabajoTest {
    // 2026-12-14 es lunes
    @Test fun lunesAntesDeLas2145EsHoy() {
        val d = retrasoHastaStops(Instant.parse("2026-12-14T10:00:00Z"))
        assertEquals(Duration.ofHours(11).plusMinutes(45), d)
    }

    @Test fun viernesTardeVaAlLunes() {
        val d = retrasoHastaStops(Instant.parse("2026-12-11T22:00:00Z"))
        assertEquals(Duration.ofDays(2).plusHours(23).plusMinutes(45), d)
    }

    @Test fun sabadoVaAlLunes() {
        val d = retrasoHastaStops(Instant.parse("2026-12-12T12:00:00Z"))
        assertEquals(Duration.ofDays(2).plusHours(9).plusMinutes(45), d)
    }

    @Test fun diaHabil() {
        assertTrue(esDiaHabilStops(Instant.parse("2026-12-11T21:50:00Z")))
        assertTrue(esDiaHabilStops(Instant.parse("2026-12-12T00:30:00Z")))
        assertFalse(esDiaHabilStops(Instant.parse("2026-12-12T15:00:00Z")))
        assertFalse(esDiaHabilStops(Instant.parse("2026-12-13T15:00:00Z")))
    }

    private fun a(s: String, t: String = "VENTA") = AlertaBot(s, t, "detalle")

    @Test fun alertasNuevasMismoDiaSoloFaltantes() {
        val previa = AlertaStopsAvisada("2026-12-11", setOf("AAPL"))
        val r = alertasNuevas(listOf(a("AAPL"), a("MSFT")), previa, "2026-12-11")
        assertEquals(listOf("MSFT"), r.map { it.simbolo })
    }

    @Test fun alertasNuevasOtroDiaTodas() {
        val previa = AlertaStopsAvisada("2026-12-10", setOf("AAPL"))
        assertEquals(1, alertasNuevas(listOf(a("AAPL")), previa, "2026-12-11").size)
        assertEquals(1, alertasNuevas(listOf(a("AAPL")), null, "2026-12-11").size)
    }

    @Test fun unirPrefiereVivas() {
        val r = unirAlertas(listOf(AlertaBot("AAPL", "TRAILING STOP", "vivo")), listOf(a("aapl"), a("MSFT")))
        assertEquals(2, r.size)
        assertEquals("vivo", r.first { it.simbolo.uppercase() == "AAPL" }.detalle)
    }

    @Test fun versionNueva() {
        assertTrue(hayVersionNueva("v1.0.13", "1.0.12", null))
        assertFalse(hayVersionNueva("v1.0.12", "1.0.12", null))
        assertFalse(hayVersionNueva("v1.0.13", "1.0.12", "v1.0.13"))
        assertFalse(hayVersionNueva(null, "1.0.12", null))
        assertFalse(hayVersionNueva("", "1.0.12", null))
    }

    @Test fun compraDelMes() {
        val d = DecisionBot(etf = DecisionActivo("VT", 100000.0, ""))
        assertTrue(debeAvisarCompra(d, "2026-12-11T10:00:00Z", null))
        assertFalse(debeAvisarCompra(d, "2026-12-11T10:00:00Z", "2026-12-11T10:00:00Z"))
        assertFalse(debeAvisarCompra(d.copy(compraMesRegistrada = "2026-12-01"), "x", null))
        assertFalse(debeAvisarCompra(DecisionBot(), "2026-12-11T10:00:00Z", null))
    }
}
