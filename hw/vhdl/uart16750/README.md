# UART16750 VHDL sources

These sources come from [GHswitt/uart16750](https://github.com/GHswitt/uart16750),
a synthesizable 16550/16750 UART originally authored by Sebastian Witt.
The VHDL files retain their author notices and BSD-3-Clause SPDX identifiers;
see the included [license](LICENSE).

## Local baud-divisor compatibility fix

`uart_baudgen.vhd` has a local correction to preserve standard 16450/16750
software divisor semantics. The imported implementation counted from zero
through `DIVIDER`, producing a tick every `DIVIDER + 1` enabled clock cycles.
It now counts from zero through `DIVIDER - 1`, producing a tick every
`DIVIDER` enabled cycles. Tick generation is qualified by `CE`; `CLEAR`
resets the counter and suppresses a tick. A zero divisor holds the generator
stopped and clears the counter.

With `BAUDCE` held high:

```text
baud = CLK frequency / (16 × divisor)
25,000,000 / (16 × 50) = 31,250 baud
```

Keep the existing MIDI divisor **50** (`DLL = 50`, `DLM = 0`); no workaround
using 49 is required. Divisor 1 generates a tick on every enabled clock cycle.
This correction addresses baud timing; it does not establish full UART
compatibility or hardware validation of the integration.

## FIFO implementation

`slib_fifo.vhd` is the generic FIFO implementation. The alternative
`slib_fifo_cyclone2.vhd` targets Altera Cyclone II and defines the same
`slib_fifo` entity; do not include both implementations in the ECP5 build.
The two-UART ECP5 build uses 54 block RAMs (unchanged) and 88 TRELLIS_RAMW
resources, versus 48 TRELLIS_RAMW before replacement. The EmuTOS console FIFO driver subsequently passed console operation and two
256 KiB XYZ transfers with completion and matching hashes at 156,250 baud.
See [serial validation](../../../doc/serial.md#validation) for the final
configuration, historical resource figures and remaining stress checks.
