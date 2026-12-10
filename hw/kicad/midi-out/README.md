# RT68ICE MIDI OUT - SN7407N

Open `midi-out-7407.kicad_pro` in KiCad 9. The project contains one schematic,
using the SN7407N already in the component inventory. `../../../doc/schematics/midi-out-7407.pdf` is
the matching one-page drawing. There is no PCB layout. Basic MIDI OUT to an
MT32-pi was confirmed with the SN7407N prototype on 2026-11-29.

## Connections

J1 uses PMOD host pin numbering:
- Pin 2: FPGA UART TX, 3.3 V logic.
- Pin 5: GND.
- Pin 6: 3.3 V, used only for the TX pull-up.
- Pins 1, 3 and 4: unconnected.

J3 is a separate power header: pin 1 = regulated 5 V (+/-5%), pin 2 = GND.
The IceSugar Pro expansion-board pin map shows dedicated 5 V positions on
P1, P2, P4 and P6. No physical header position or FPGA I/O has been assigned
in this drawing. Confirm actual connector orientation and voltage before wiring.
Keep the standard PMOD power pins at 3.3 V; never connect 5 V to an FPGA I/O.
Use the board's own supply with common ground, rather than an independently
powered driver connected to an unpowered FPGA.

U1 is SN7407N, DIP-14:
- Pin 14: 5 V; pin 7: GND.
- Pin 1: UART TX; pin 2: open-collector output through R2 to DIN pin 5.
- Unused inputs 3, 5, 9, 11 and 13: GND.
- Unused outputs 4, 6, 8, 10 and 12: unconnected.

The TTL-compatible input accepts the FPGA's 3.3 V TX. UART high releases the
output; UART low sinks MIDI current. R3 pulls TX up to 3.3 V while the FPGA
pin is high impedance. There is no 5 V pull-up on the FPGA signal.

J2 is a female 5-pin DIN socket with a 180-degree arrangement:
- Pin 4: current source from 5 V through R1.
- Pin 5: current return through R2 to U1 pin 2.
- Pin 2: shield/ground; pins 1 and 3: unconnected.

Select the DIN footprint only after choosing a socket. Solder-side and
mating-side views are mirrored: follow the actual socket datasheet.

## Parts

- U1: SN7407N, DIP-14. An SN7407DR in SOIC-14 is an option for a future PCB;
  it uses the same pin numbering but requires a different footprint.
- R1, R2: 220 ohms, 0.25 W, +/-5% or better.
- R3: 10 kilohms, ordinary 0.25 W resistor.
- C1: 100 nF ceramic, placed close to U1 pins 14 and 7.
- J1: PMOD-compatible six-position header; orientation to suit the host.
- J2: female DIN-5 180-degree socket; footprint not yet selected.
- J3: two-position power header for the separate 5 V feed and ground.

Existing resistor/capacitor footprints are suggestions and must match actual parts.
The embedded symbols and local RT68ICE symbol library are supplied for editing.
The 7407 symbol shows all six channels and the exact TI DIP-14 pin numbering.

## UART configuration

Use 31,250 baud, 8N1, idle high. At the existing 25 MHz UART clock, the
UART16750 divider, with the local compatibility fix, is exactly 50: DLL = 0x32, DLM = 0x00. No PLL change is needed.
One bit takes 32 microseconds; an 8N1 frame takes 320 microseconds.
The MIDI UART instance and bus mapping are implemented in `main`; the
current instance uses UART16750 in place of the original T16450. Current constraints assign TX to K4 and RX to H3 (pulled up while
unused). The interface header's TX signal should be wired to K4; no complete
expansion-header row is assumed to match this drawing. See the
[standalone MT32-pi / GM test](../../../doc/midi.md) for upload instructions.
EmuTOS BIOS MIDI output and XBIOS `Midiws()` support are implemented and
hardware-tested. MIDI FIFO driver support and MIDI IN remain follow-up work.
The buffer replacement does not change this output circuit or MIDI baud rate.

## Output fault-current checks

At 5.25 V maximum and 209-ohm minimum resistor values, a one-resistor rail
fault is bounded by 5.25/209 = 25.2 mA, below the SN7407's 40 mA sink rating.
Resistor dissipation is at most 5.25^2/209 = 0.132 W, below 0.25 W. A DIN
4-to-5 short goes through both resistors and is bounded by 12.6 mA.
These checks apply to output cable shorts within the 0-5.25 V rails. They do
not establish protection against arbitrary external voltages, supply reversal
or assembly errors. Optional RF ferrites are omitted. No fault, EMI/EMC or full MIDI
conformance testing has been performed.

## Verification

KiCad 9.0.8 loaded/exported the single-sheet project. Its electrical-rule
check reports zero errors and zero warnings. The exported netlist preserves
the previous 7407 circuit after renaming and reannotation. The PDF was
rendered and visually checked. The superseded 245 and 1G07 alternatives
were removed from this project after choosing the 7407 implementation.

## References

- [MIDI electrical specification, local copy](../../../doc/MIDI-10-Electrical-Specification-Update.pdf)
- [Official MIDI electrical specification](https://midi.org/wp-content/uploads/wpforo/default_attachments/1709416667-ca33-MIDI-10-Electrical-Specification-Update.pdf)
- [TI SN7407 pinout, TTL input thresholds and current limits](https://www.ti.com/lit/ds/symlink/sn7407.pdf)
- [TI SN7407DR surface-mount version](https://www.ti.com/product/SN7407/part-details/SN7407DR)
- [IceSugar Pro expansion-board pin map](https://github.com/wuxx/icesugar-pro/blob/master/doc/iCESugar-pro-pinmap.png)
- [Digilent PMOD specification, UART pinout on printed page 8](https://digilent.com/reference/_media/reference/pmod/pmod-interface-specification-1_2_0.pdf)
