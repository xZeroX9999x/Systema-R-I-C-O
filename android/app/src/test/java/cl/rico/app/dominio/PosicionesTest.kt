package cl.rico.app.dominio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class PosicionesTest {

    private fun op(
        fecha: String, ticker: String, tipo: TipoOperacion, monto: Double, precio: Double,
        usd: Double = 1000.0, nota: String = "",
    ) = Operacion(LocalDate.parse(fecha), ticker, tipo, monto, precio, usd, nota)

    private val c = TipoOperacion.COMPRA
    private val v = TipoOperacion.VENTA

    @Test
    fun costoMedioDeDosCompras() {
        val pos = posicionesDesdeOperaciones(listOf(
            op("2024-01-10", "VT", c, 100000.0, 100.0),
            op("2024-02-10", "VT", c, 200000.0, 200.0),
        ))
        val p = pos.getValue("VT")
        assertEquals(2.0, p.unidades, 1e-9)
        assertEquals(150.0, p.precioCompra, 1e-9)
        assertEquals(300.0, p.invertidoUsd, 1e-9)
        assertEquals(LocalDate.parse("2024-01-10"), p.fechaCompra)
        assertEquals("operaciones", p.origen)
    }

    @Test
    fun ventaParcialNoCambiaElCostoMedio() {
        val pos = posicionesDesdeOperaciones(listOf(
            op("2024-01-10", "VT", c, 100000.0, 100.0),
            op("2024-02-10", "VT", c, 200000.0, 200.0),
            op("2024-03-10", "VT", v, 100000.0, 150.0),
        ))
        val p = pos.getValue("VT")
        assertEquals(2.0 - 100000.0 / 1000 / 150.0, p.unidades, 1e-9)
        assertEquals(150.0, p.precioCompra, 1e-9)
    }

    @Test
    fun cierreYReaperturaConNuevaFecha() {
        val base = listOf(
            op("2024-01-10", "NVDA", c, 100000.0, 100.0),
            op("2024-02-10", "NVDA", v, 150000.0, 150.0),
        )
        assertFalse(posicionesDesdeOperaciones(base).containsKey("NVDA"))

        val pos = posicionesDesdeOperaciones(base + op("2024-03-10", "NVDA", c, 120000.0, 120.0))
        val p = pos.getValue("NVDA")
        assertEquals(LocalDate.parse("2024-03-10"), p.fechaCompra)
        assertEquals(120.0, p.precioCompra, 1e-9)
        assertEquals(1.0, p.unidades, 1e-9)
    }

    @Test
    fun ventaSinPosicionSeIgnora() {
        assertTrue(posicionesDesdeOperaciones(listOf(op("2024-01-10", "KO", v, 100000.0, 100.0))).isEmpty())
    }

    @Test
    fun ordenaPorFechaAunqueLleguenDesordenadas() {
        val pos = posicionesDesdeOperaciones(listOf(
            op("2024-02-10", "VT", v, 100000.0, 100.0),
            op("2024-01-10", "VT", c, 200000.0, 100.0),
        ))
        assertEquals(1.0, pos.getValue("VT").unidades, 1e-9)
    }

    @Test
    fun csvIdaYVueltaConNotaConComa() {
        val ops = listOf(
            op("2026-12-01", "NVDA", c, 12500.0, 130.5, 950.0, "compra \"mensual\", parte 1"),
            op("2026-12-02", "VT", v, 30000.5, 100.25, 951.1, ""),
        )
        val texto = serializarOperaciones(ops)
        assertTrue(texto.startsWith("fecha,ticker,tipo,monto_clp,precio,usd_clp,nota\n"))
        assertTrue(texto.contains("2026-12-01,NVDA,COMPRA,12500,130.5,950,\"compra \"\"mensual\"\", parte 1\"\n"))
        assertEquals(ops, parsearOperaciones(texto))
    }

    @Test
    fun parseaIgnorandoFilasInvalidas() {
        val ops = parsearOperaciones(
            "fecha,ticker,tipo,monto_clp,precio,usd_clp,nota\r\n" +
                "2024-01-10,VT,COMPRA,100000,100,1000,ok\r\n" +
                "no-es-fecha,VT,COMPRA,100000,100,1000,\r\n" +
                "2024-01-11,,COMPRA,100000,100,1000,\r\n" +
                "2024-01-12,VT,COMPRA,-1,100,1000,\r\n" +
                "2024-01-13,VT,REGALO,100,100,1000,\r\n",
        )
        assertEquals(1, ops.size)
        assertEquals("ok", ops[0].nota)
    }

    @Test
    fun formatoDeNumeros() {
        assertEquals("30000", formatearNumero(30000.0))
        assertEquals("130.5", formatearNumero(130.5))
        assertEquals("0.00001", formatearNumero(0.00001))
    }
}
