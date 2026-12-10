package dev.d3spr.darkfield.garage.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class DueTest {
    private val jan1 = LocalDate.of(2026, 1, 1).toEpochDay()
    private fun day(m: Int, d: Int) = LocalDate.of(2026, m, d).toEpochDay()
    private val oil = ServiceItem(carId = "c", name = "oil", intervalMiles = 5000, intervalMonths = 6, lastMiles = 10_000.0, lastDate = jan1)

    @Test fun `miles drive the stage`() {
        val ok = Due.status(oil, 14_000.0, day(2, 1))
        assertEquals(Stage.OK, ok.stage)
        assertEquals(1000.0, ok.milesLeft!!, 0.001)
        assertEquals(0.8f, ok.used, 0.001f)
        assertEquals(Stage.SOON, Due.status(oil, 14_600.0, day(2, 1)).stage)
        assertEquals(Stage.OVERDUE, Due.status(oil, 15_100.0, day(2, 1)).stage)
    }

    @Test fun `months drive the stage too, whichever comes first`() {
        assertEquals(day(7, 1), Due.status(oil, 11_000.0, day(2, 1)).dueDate)
        assertEquals(Stage.SOON, Due.status(oil, 11_000.0, day(6, 15)).stage)
        assertEquals(Stage.OVERDUE, Due.status(oil, 11_000.0, day(7, 2)).stage)
    }

    @Test fun `soon window shrinks for short intervals`() {
        val rotate = oil.copy(intervalMiles = 1000, intervalMonths = null)
        assertEquals(Stage.OK, Due.status(rotate, 10_700.0, day(2, 1)).stage)
        assertEquals(Stage.SOON, Due.status(rotate, 10_950.0, day(2, 1)).stage)
    }

    @Test fun `date-only items count down to their date`() {
        val plates = ServiceItem(carId = "c", name = "registration", dueDate = day(3, 11))
        assertTrue(plates.dateOnly)
        assertEquals(Stage.SOON, Due.status(plates, null, day(3, 1)).stage)
        assertEquals(Stage.OK, Due.status(plates, null, day(1, 1)).stage)
        assertEquals(Stage.OVERDUE, Due.status(plates, null, day(3, 12)).stage)
    }

    @Test fun `nothing to go on is unset`() {
        assertEquals(Stage.UNSET, Due.status(oil.copy(lastMiles = null, lastDate = null), 12_000.0, day(2, 1)).stage)
        assertEquals(Stage.UNSET, Due.status(oil.copy(intervalMonths = null), null, day(2, 1)).stage)
    }

    @Test fun `attention lists worst first and skips the fine ones`() {
        val car = Car(id = "c", name = "Cruze", odometerMiles = 14_600.0, odometerAt = 1)
        val items = listOf(
            oil,
            oil.copy(id = "air", name = "air filter", intervalMiles = 15_000, intervalMonths = null),
            ServiceItem(id = "reg", carId = "c", name = "registration", dueDate = day(1, 20)),
        )
        val list = Due.attention(GarageData(cars = listOf(car), items = items), car, day(2, 1))
        assertEquals(listOf("reg", oil.id), list.map { it.first.id })
    }
}

class OdometerTest {
    private val day = 86_400_000L
    private val car = Car(name = "Cruze", odometerMiles = 120_000.0, odometerAt = 10 * day)

    @Test fun `asks when it's never been set`() = assertTrue(Odometer.shouldAsk(Car(name = "new"), 0))

    @Test fun `asks after enough miles or enough days of driving`() {
        assertFalse(Odometer.shouldAsk(car, 100 * day))
        assertTrue(Odometer.shouldAsk(car.copy(milesSince = 600.0), 11 * day))
        assertTrue(Odometer.shouldAsk(car.copy(milesSince = 10.0), 41 * day))
        assertFalse(Odometer.shouldAsk(car.copy(milesSince = 10.0), 20 * day))
    }

    @Test fun `never asks when the car reports its own`() =
        assertFalse(Odometer.shouldAsk(car.copy(odometerFromCar = true, milesSince = 9000.0), 400 * day))

    @Test fun `trips add up and a confirmation resets them`() {
        val driven = Odometer.addTrip(Odometer.addTrip(car, 12.5), 7.5)
        assertEquals(120_020.0, driven.odometer, 0.001)
        val fixed = Odometer.confirm(driven, 120_031.0, 50 * day)
        assertEquals(120_031.0, fixed.odometer, 0.001)
        assertEquals(0.0, fixed.milesSince, 0.0)
        assertEquals(50 * day, fixed.odometerAt)
    }
}

class FuelTest {
    private fun fill(id: String, miles: Double, gallons: Double, total: Double, full: Boolean = true, note: String = "") =
        FuelFill(id = id, carId = "c", date = LocalDate.of(2026, 3, 1).toEpochDay() + miles.toLong() / 100, miles = miles, gallons = gallons, total = total, full = full, note = note)

    private val fills = listOf(
        fill("f3", 1600.0, 12.0, 36.0),
        fill("p0", 900.0, 4.0, 12.0, full = false),
        fill("f1", 1000.0, 10.0, 30.0),
        fill("p1", 1150.0, 3.0, 9.0, full = false, note = "Shell, 87"),
        fill("f2", 1300.0, 7.0, 21.0),
    )

    @Test fun `spans run full to full and fold in partials`() {
        val spans = Fuel.spans(fills)
        assertEquals(listOf("f2", "f3"), spans.map { it.fillId })
        assertEquals(30.0, spans[0].mpg, 0.001)
        assertEquals(25.0, spans[1].mpg, 0.001)
        assertEquals(600.0 / 22.0, Fuel.average(spans)!!, 0.001)
    }

    @Test fun `no average without a span`() {
        assertNull(Fuel.average(Fuel.spans(fills.take(2))))
        assertNull(Fuel.costPerMile(fills.take(1)))
    }

    @Test fun `cost per mile skips the first fill's money`() =
        assertEquals((9.0 + 30.0 + 21.0 + 36.0) / 700.0, Fuel.costPerMile(fills)!!, 0.0001)

    @Test fun `csv is sorted, quoted and carries mpg`() {
        val lines = Fuel.csv(fills, "Cruze").trimEnd().lines()
        assertEquals("car,date,odometer_mi,gallons,total,price_per_gal,full,mpg,note", lines[0])
        assertEquals(6, lines.size)
        assertTrue(lines[1].startsWith("Cruze,2026-03-10,900.0,4.000,12.00,3.000,no,,"))
        assertTrue(lines[3].endsWith(",no,,\"Shell, 87\""))
        assertTrue(lines[4].contains(",yes,30.0,"))
    }
}
