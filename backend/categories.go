package main

import (
	"strings"
)

// NormalizeCategory maps raw LCSC (English) and Mouser (English/Czech) category strings
// and descriptions into a clean, consistent set of top-level component categories.
func NormalizeCategory(rawCategory, description string) string {
	text := strings.ToLower(strings.TrimSpace(rawCategory + " " + description))
	if text == "" {
		return "Uncategorized"
	}

	switch {
	case containsAny(text, "microcontroller", "mikrokontrol", "mcu", "stm32", "esp32", "atmega", "attiny", "rp2040", "fpga", "cpld", "microprocessor"):
		return "Microcontrollers"
	case containsAny(text, "resistor", "rezistor", "odpor", "potentiometer", "trimmer", "varistor", "thermistor"):
		return "Resistors"
	case containsAny(text, "capacitor", "mlcc", "kondenzátor", "kondenzator", "tantalum", "electrolytic"):
		return "Capacitors"
	case containsAny(text, "inductor", "choke", "ferrite", "coil", "induktor", "cívka", "civka", "tlumivka", "transformer"):
		return "Inductors"
	case containsAny(text, "mosfet", "transistor", "tranzistor", "igbt", "bjt", "jfet", "darlington"):
		return "Transistors"
	case containsAny(text, "diode", "dioda", "rectifier", "schottky", "zener", "tvs", "led", "opto", "backlight", "photodiode", "optocoupler"):
		return "Diodes & Opto"
	case containsAny(text, "connector", "konektor", "header", "socket", "zásuvka", "zasuvka", "terminal block", "usb", "pin strip", "jack", "plug"):
		return "Connectors"
	case containsAny(text, "switch", "spínač", "spinac", "tlačítko", "tlacitko", "relay", "relé", "rele", "pushbutton", "tactile"):
		return "Switches & Relays"
	case containsAny(text, "crystal", "krystal", "oscillator", "oscilátor", "oscilator", "resonator", "rezonátor"):
		return "Crystals & Timing"
	case containsAny(text, "sensor", "senzor", "čidlo", "cidlo", "accelerometer", "gyro", "hall effect", "temperature sensor"):
		return "Sensors"
	case containsAny(text, "fuse", "pojistka", "ptc", "circuit protection"):
		return "Protection"
	case containsAny(text, "regulator", "regulátor", "regulator", "converter", "měnič", "menic", "ldo", "charge pump", "pmic", "amplifier", "zesilovač", "op-amp", "comparator", "logic", "interface", "driver", "adc", "dac", "memory", "eeprom", "flash", "ic", "integrovaný"):
		return "ICs & Power"
	}

	raw := strings.TrimSpace(rawCategory)
	if raw != "" {
		return raw
	}
	return "Other"
}

func containsAny(haystack string, needles ...string) bool {
	for _, n := range needles {
		if strings.Contains(haystack, n) {
			return true
		}
	}
	return false
}
