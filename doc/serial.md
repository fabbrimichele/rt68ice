## Serial
The console and MIDI ports use the [GHswitt UART16750 core](https://github.com/GHswitt/uart16750)
through `Uart16750Device`. The original T16450 sources remain available for
reference, but the current top level does not instantiate them. Console
registers remain at `$02104000`, MIDI at `$021C4000`, with upper-byte accesses.
The console remains at 57,600 baud and MIDI at 31,250 baud. FIFOs are disabled
by the current software; enabling them and updating driver handling is follow-up work.
See the [imported source notes](../hw/vhdl/uart16750/README.md) for attribution
and the local baud-divisor compatibility fix.

### How To
To test the serial 
* open a terminal, e.g.:
  ```bash
  picocom -b 19200 /dev/ttyACM0
  ```
* program the FPGA with the program `serial_test`.

### How calculate the baud divisor
```
divisor = UART Clock / 16 / baud
```
e.g. 
```
divisor = 31.250 MHz / 16 / 19200 = 101
31.250 MHz / 16 / 101 = 19337 
```


## Upload progress

The host uploader shows the percentage sent, bytes sent/total and percentage
remaining automatically:

```sh
python3 tools/serial_load.py --port /dev/ttyACM0 --baud 57600 target/app/blink.bin
```

A terminal gets one updating line; redirected output gets updates roughly every
10 percent. Counts include the monitor image header. Progress advances after
each 1 KiB chunk has drained from the host serial driver; 100 percent describes
serial transmission, not confirmation of the monitor's CRC check. The transfer
format, automatic `run` command and `--no-run` option are unchanged.

## UART16750 integration (2026-12-06)

Both console and MIDI use independent UART16750 instances. The BlackBox includes
its supporting VHDL entities and the generic FIFO, excluding the Cyclone II
alternative. The Makefile elaborates `uart_16750` instead of `T16450`.
The local baud-generator correction produces a 16x tick every N enabled clock
cycles for divisor N, preserving the existing software divisors (including
50 for MIDI at 25 MHz). Clock enables gate ticks, clear suppresses ticks and a
zero divisor stops the generator.

Validation:

- `sbt compile` passed. A temporary GHDL baud-generator test passed divisors
  1, 2, 27, 50 and 65535, clock-enable pauses, clear, reset and zero-divisor
  handling. The temporary test is not part of the repository.
- The user built and routed the complete 68020 design. All reported clock
  domains passed: system 28.27 MHz against 25 MHz, SDRAM 90.56 against 50,
  USB 73.19 against 12, HDMI 269.54 against 125, VGA 44.19 against 25 and
  reference input 190.19 against 25. This does not replace full timing/CDC checks.
- Reported resources: 21,606/24,288 TRELLIS_COMB, 5,913/24,288 TRELLIS_FF,
  54/56 DP16KD, 11/28 MULT18X18D and 88/3,036 TRELLIS_RAMW. Logic headroom
  is 2,682 cells (11.0%); two block RAMs remain free.
- MIDI playback worked with the first UART replacement. After replacing the
  console UART too, console operation and upload/boot of the existing EmuTOS
  image at 57,600 baud worked. No EmuTOS rebuild was required. Final two-UART
  MIDI playback has not been separately reported.

These checks cover basic transmission/reception with FIFOs disabled. FIFO
full/empty behaviour, 64-byte mode, sustained RX traffic, receive interrupts,
timeouts and higher console speeds remain to be tested. The slower build is
an observation; its cause has not been isolated to a particular UART module.
