package app.aaps.plugins.eversense.packets

import app.aaps.plugins.eversense.packets.e3.GetLinkedSensorSerialPacket
import app.aaps.plugins.eversense.packets.e365.GetSensorInformationPacket
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class SensorSerialNumberTest {

    @Test
    fun `E3 ignores the upper register byte and blank serials`() {
        val packet = GetLinkedSensorSerialPacket()
        val blank = GetLinkedSensorSerialPacket()
        packet.appendData(ubyteArrayOf(0u, 0u, 0u, 0u, 0x56u, 0x34u, 0x12u, 0xABu))
        blank.appendData(ubyteArrayOf(0u, 0u, 0u, 0u, 0xFFu, 0xFFu, 0xFFu, 0xFFu))

        assertEquals(0x123456.toString(), packet.parseResponse()?.serialNumber)
        assertNull(blank.parseResponse()?.serialNumber)
    }

    @Test
    fun `365 reverses the linked serial bytes and excludes the final two bytes`() {
        val packet = GetSensorInformationPacket()
        val response = UByteArray(114)
        response[103] = 10u
        ubyteArrayOf(0x11u, 0x22u, 0x33u, 0x44u, 0x55u, 0x66u, 0x77u, 0x88u, 0x99u, 0xAAu)
            .copyInto(response, destinationOffset = 104)
        packet.appendData(response)

        assertEquals("8877665544332211", packet.sensorSerialNumber())
    }
}
