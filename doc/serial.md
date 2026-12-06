## Serial
The console and MIDI ports use the [GHswitt UART16750 core](https://github.com/GHswitt/uart16750)
through `Uart16750Device`. The original T16450 sources remain available for
reference, but the current top level does not instantiate them. Console
registers remain at `$02104000`, MIDI at `$021C4000`, with upper-byte accesses.
The monitor uses 312,500 baud with 64-byte RX/TX FIFOs; MIDI remains at
31,250 baud. Monitor handoff disables the console FIFOs for existing programs
and EmuTOS, retaining the faster baud rate. MIDI FIFO driver support remains
follow-up work.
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
python3 tools/serial_load.py --port /dev/ttyACM0 target/app/blink.bin
```

A terminal gets one updating line; redirected output gets updates roughly every
10 percent. Counts include the monitor image header. Progress advances after
each 1 KiB chunk has drained from the host serial driver; 100 percent describes
serial transmission, not monitor CRC acceptance. After sending, the uploader
waits briefly and sends `run` unless `--no-run` is selected, preserving the
original upload behaviour. It does not read or flush monitor replies, so
picocom can remain open at the same baud rate to display them. Check the
monitor's `Done.` or error message there. The image format is unchanged.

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

## Faster monitor and 64-byte FIFOs

The monitor initializes the console to **312,500 baud, 8N1** with divisor 5
at 25 MHz. It writes FCR `$27` while DLAB is set to enable and clear both
64-byte FIFOs, then clears DLAB and keeps interrupts disabled. The loader
polls RX and consumes queued bytes while validating the image CRC. TX FIFO
mode is enabled, but character output still conservatively waits for TX
empty; software transmit batching is not implemented in this change.

This change is on `monitor-uart-fifo`. It requires rebuilding and programming
the FPGA bitstream because the monitor is embedded in ROM:

```sh
make rt68ice.bit
make prog
make serial-open
```

Picocom can remain open at 312,500 baud to display monitor replies while the
uploader sends data. Do not type into picocom during the transfer. The Makefile
and uploader default to 312,500 baud:

```sh
make serial-load BIN=sdram_test.bin
python3 tools/serial_load.py --port /dev/ttyACM0 ../emutos-ice/emutos-rt68ice.img
```

The Linux uploader uses `termios2`/`BOTHER` for this custom baud rate and
checks that the tty driver reports the requested speed. Its custom-rate ABI
matches asm-generic Linux termios2 (including x86 and ARM). The USB serial
bridge must actually support the rate; tty readback is not a measurement of
physical baud accuracy. Picocom must also support custom baud rates.
For older monitor bitstreams, explicitly use `--baud 57600`, or
`make serial-load BIN=sdram_test.bin SERIAL_BAUD=57600`. Changing the host
option alone does not change the FPGA's baud rate.

Before `run` or automatic flash boot, the monitor waits for TX to finish and
disables both console FIFOs. Existing EmuTOS compares the complete IIR byte
against `$04` and cannot handle FIFO status bits/timeouts; leaving FIFOs enabled
would break its receive interrupt handling. EmuTOS inherits **312,500 baud**
from the monitor and requires no rebuild for this FIFO-off handoff. Returning
through monitor TRAP #14, or the monitor bus-error recovery, restores the fast
monitor configuration and clears the queues. The separate serial demo ROMs
retain their 57,600-baud/FIFO-off initialization defaults. Programs that
explicitly reconfigure the console can change its baud until returning to the
monitor. MIDI initialization and speed are unchanged.

Local validation passed firmware/application assembly and FPGA HDL elaboration.
A temporary GHDL UART simulation verified monitor initialization, FIFO status,
a full 64-byte RX burst, 64 queued TX frames at 312,500 baud, FIFO-off
handoff and restoration of monitor FIFO mode. Linux PTY tests
verified standard/custom baud configuration and a 76,800-byte upload. The
original send-delay-run behaviour is retained without reading acknowledgements,
so a separate terminal can display monitor replies; `--no-run` suppresses RUN.

On 2026-12-06, the supplied monitor output showed CRC acceptance of the
234,980-byte EmuTOS image at `$01F80000` over the faster connection. After
restoring the uploader's original send-delay-run flow, the user confirmed
that everything worked. The removed acknowledgement reader had competed with
picocom for replies; the final uploader neither reads nor flushes them.
This establishes initial board operation, not a sustained-traffic or repeated
transfer stress result. Detailed elapsed upload timings were not recorded.
The earlier hardware results above describe the 57,600-baud/FIFO-off baseline.

On hardware, check the prompt and console input first, then repeatedly load a
small program and the larger EmuTOS image. Require CRC acceptance each time;
check program output, return to monitor and EmuTOS serial input/output. Compare
elapsed transfer times before considering any further speed increase. Raw 8N1
wire throughput rises from 5,760 to 31,250 bytes/s (about 5.43x); actual end-to-end
upload speed is not yet measured.
