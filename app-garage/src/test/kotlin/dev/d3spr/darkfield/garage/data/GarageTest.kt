package dev.d3spr.darkfield.garage.data

import android.app.Application
import dev.d3spr.darkfield.garage.obd.CodeKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The store end to end. Garage is a process singleton, so every test works on its own fresh car.
 * A bare Application: GarageApp would reach for WorkManager, whose startup provider Robolectric never runs.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class GarageTest {
    private val day = 86_400_000L
    private val t0 = 1_800_000_000_000L

    @Before fun setUp() = Garage.init(RuntimeEnvironment.getApplication())

    @Test fun `a new car is active and comes with the usual items`() {
        val car = Garage.addCar("Cruze")
        assertEquals(car.id, Garage.value.settings.activeCar)
        assertEquals(defaultItems(car.id).size, Garage.value.itemsFor(car.id).size)
        assertTrue(Garage.value.itemsFor(Garage.addCar("Bare", withDefaults = false).id).isEmpty())
    }

    @Test fun `scans track new, returning and vanished codes`() {
        val id = Garage.addCar("Cruze").id
        val first = Garage.recordScan(id, mapOf(
            CodeKind.STORED to listOf("P0171"),
            CodeKind.PENDING to listOf("P0300"),
            CodeKind.PERMANENT to listOf("P0171"),
        ), now = 1000)
        assertEquals(listOf("P0171", "P0300"), first)

        // Only stored codes read this time: pending ones are left alone.
        assertTrue(Garage.recordScan(id, mapOf(CodeKind.STORED to listOf("P0171")), now = 2000).isEmpty())
        val codes = Garage.value.codesFor(id)
        assertEquals(2000, codes.single { it.kind == CodeKind.STORED }.lastSeen)
        assertTrue(codes.single { it.kind == CodeKind.PENDING }.active)

        Garage.recordScan(id, mapOf(CodeKind.PENDING to emptyList()), now = 3000)
        assertEquals(3000L, Garage.value.codesFor(id).single { it.kind == CodeKind.PENDING }.goneAt)

        Garage.markCleared(id, now = 4000)
        val after = Garage.value.codesFor(id)
        assertTrue(after.single { it.kind == CodeKind.STORED }.clearedByUs)
        assertTrue("permanent codes outlive a clear", after.single { it.kind == CodeKind.PERMANENT }.active)
    }

    @Test fun `a fill goes to the trash, comes back, and is purged after 30 days`() {
        val id = Garage.addCar("Cruze").id
        val receipt = Garage.receipt("fill-a.jpg").also { Garage.receiptsDir(); it.writeText("jpeg") }
        val fill = FuelFill(carId = id, date = 20_000, miles = 1000.0, gallons = 10.0, total = 30.0, receipt = receipt.name)
        Garage.saveFill(fill)
        Garage.saveFill(fill.copy(total = 31.0))
        assertEquals(31.0, Garage.value.fillsFor(id).single().total, 0.0)

        Garage.trashFill(fill.id, now = t0)
        assertTrue(Garage.value.fillsFor(id).isEmpty())
        val entry = Garage.trash().first { it.id == fill.id }
        Garage.restore(entry)
        assertEquals(1, Garage.value.fillsFor(id).size)

        Garage.trashFill(fill.id, now = t0)
        Garage.purge(t0 + 29 * day)
        assertNotNull(Garage.value.fills.firstOrNull { it.id == fill.id })
        assertTrue(receipt.exists())
        Garage.purge(t0 + 31 * day)
        assertNull(Garage.value.fills.firstOrNull { it.id == fill.id })
        assertFalse(receipt.exists())
    }

    @Test fun `purging a car takes its fills' receipts with it`() {
        val id = Garage.addCar("Old car").id
        val receipt = Garage.receipt("fill-b.jpg").also { Garage.receiptsDir(); it.writeText("jpeg") }
        Garage.saveFill(FuelFill(carId = id, date = 20_000, miles = 500.0, gallons = 8.0, total = 24.0, receipt = receipt.name))
        Garage.trashCar(id, now = t0)
        Garage.purge(t0 + 31 * day)
        assertTrue(Garage.value.cars.none { it.id == id })
        assertTrue(Garage.value.fills.none { it.carId == id })
        assertFalse(receipt.exists())
    }

    @Test fun `marking done restarts the interval and logs it`() {
        val id = Garage.addCar("Cruze").id
        val item = Garage.value.itemsFor(id).first { !it.dateOnly }
        Garage.setNotified(item.id, Stage.OVERDUE)
        Garage.markDone(item.id, date = 20_000, miles = 12_000.0, cost = 40.0, note = "")
        val done = Garage.value.items.single { it.id == item.id }
        assertEquals(20_000L, done.lastDate)
        assertEquals(12_000.0, done.lastMiles!!, 0.0)
        assertEquals(Stage.UNSET, done.notified)
        assertEquals(1, Garage.value.logsFor(item.id).size)

        val plates = ServiceItem(carId = id, name = "registration", dueDate = 20_010)
        Garage.saveItem(plates)
        Garage.markDone(plates.id, date = 20_005, miles = null, cost = null, note = "", nextDue = 20_375)
        assertEquals(20_375L, Garage.value.items.single { it.id == plates.id }.dueDate)
    }

    @Test fun `confirming the odometer starts a fresh estimate`() {
        val id = Garage.addCar("Cruze").id
        Garage.updateCar(id) { it.copy(milesSince = 42.0) }
        Garage.confirmOdometer(id, 120_500.0, now = t0)
        val car = Garage.value.cars.single { it.id == id }
        assertEquals(120_500.0, car.odometer, 0.0)
        assertTrue(car.hasOdometer)
        assertFalse(car.odometerFromCar)
    }
}
