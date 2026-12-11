package org.assimbly.dil.blocks.connections.database.kerberos;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class KdcAddressTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "dc01.corp.example.com|dc01.corp.example.com|88",
            "dc01.corp.example.com:1088|dc01.corp.example.com|1088",
            "10.0.0.5|10.0.0.5|88",
            "10.0.0.5:88|10.0.0.5|88",
            "2001:db8::1|2001:db8::1|88",
            "[2001:db8::1]|2001:db8::1|88",
            "[2001:db8::1]:1088|2001:db8::1|1088",
            " dc01 |dc01|88",
    })
    void readsAHostWithItsPort(String value, String host, int port) {
        assertEquals(new KdcAddress(host, port), KdcAddress.parse(value));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "[2001:db8::1",          // no closing bracket
            "[2001:db8::1]abc",      // text after the bracket
            "[]",                    // empty host
            ":88",                   // empty host
            "dc01:",                 // empty port
            "dc01:abc",              // not a port
            "dc01:70000",            // out of range
            "dc01\\n kdc = evil",     // a line break (escaped below)
            "dc{01}",                // braces
            "dc 01",                 // a space
    })
    void refusesWhatIsNoHostOrPort(String value) {
        String text = value.replace("\\n", "\n");
        assertThrows(IllegalArgumentException.class, () -> KdcAddress.parse(text));
    }
}
