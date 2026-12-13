# MIDI interface bring-up

The independent MIDI UART uses `Uart16750Device` and the GHswitt UART16750
core at `$021C4000-$021C7FFF`, replacing the original T16450 instance.
The monitor console uses its independent UART at 156250 baud. MIDI uses 31,250 baud,
8N1, with divisor 50 at the 25 MHz system clock (DLL=$32, DLM=$00).
The [local baud-generator fix](../hw/vhdl/uart16750/README.md#local-baud-divisor-compatibility-fix)
preserves that divisor. The standalone MIDI OUT test uses THRE polling.
The current EmuTOS driver enables 64-byte FIFOs and tracks safe transmit
credits; its MIDI playback was confirmed on hardware on 2026-12-11. The monitor console's 64-byte FIFO
and faster baud are independent of MIDI; see [serial configuration](serial.md#current-settings).

## Hardware

Use the [SN7407N interface schematic and wiring notes](../hw/kicad/midi-out/README.md).
The current LPF assigns `midi_txd` to FPGA pin K4 and `midi_rxd` to H3, with
an RX pull-up in the original OUT-only configuration. Connect K4 to the interface's UART TX
input (7407 pin 1). H3 can remain disconnected. The drawing's PMOD pin 2
identifies the UART signal on that interface connector; use jumper wiring
from K4 rather than assuming a complete expansion-header row matches it.
Connect RT68ICE MIDI OUT to the MT32-pi interface's MIDI IN using a normal
5-pin DIN MIDI cable. Use the MT32-pi's MIDI receiver, not a direct connection
from our DIN current-loop pins to Raspberry Pi GPIO.

The interface uses a separate 5 V supply, 3.3 V for its TX pull-up and common
ground. Make wiring changes with power off. Check 7407 pin 14 at about 5 V
and its input pin 1 near 3.3 V with the FPGA TX disconnected before first use.

## Standalone test

Run from the ROM monitor with a MIDI-enabled FPGA bitstream; the older
bitstream does not map this UART. This is a monitor application, not a TOS
executable. It masks CPU interrupts during the test and restores SR on exit.
UART interrupts remain disabled; MIDI transmission uses THRE polling with a
bounded wait. All accesses are bytes at even addresses (the upper CPU lane).

Build and upload from the RT68ICE repository:

```sh
make target/app/midi_out_test.bin
python3 tools/serial_load.py --port /dev/ttyACM0 --baud 156250 target/app/midi_out_test.bin
```

Enter the monitor first. Picocom may remain open at the same baud rate to
display replies; do not type during the upload.
The script loads at `$00010000` and starts the test. Use the terminal
at 156250 baud for the menu. Alternatively, `make serial-load BIN=midi_out_test.bin`
builds the apps and uploads/runs this one. If loaded without auto-run, enter
`run 00010000` at the monitor prompt.

| Key | Action |
| --- | --- |
| `1` | One-second A4 note, MT-32 standard channel 2 |
| `2` | One-second A4 note, General MIDI channel 1 |
| `3` | C-major scale, channel 2 |
| `4` | C-major scale, channel 1 |
| `d` | Eight percussion notes, channel 10 |
| `p` | Sustain Off, All Notes Off and All Sound Off on every channel |
| `s` | Show UART LCR/LSR; idle normally reads `$0003` / `$0060` |
| `e` or Esc at menu | Send panic messages, drain output and return to monitor |

Esc during playback stops the phrase and sends the current note's explicit
Note Off before returning to the menu. Other serial keys during playback are
discarded. Melody tests select program 0, channel volume 90, expression 127,
sustain off and note velocity 80. Drum tests omit Program Change. Every note
has an explicit Note Off. The test modifies those receiver settings; exit's
panic messages affect all 16 channels.

### MT32-pi setup

Select the appropriate synthesizer on MT32-pi before choosing the test:
- MT-32 synthesis with standard channel assignment: use `1` or `3`.
- General MIDI SoundFont / FluidSynth: use `2` or `4`.
- MT-32 alternate channel assignment: channel-1 tests `2`/`4` can also be used,
  but the patch remains an MT-32 patch rather than a GM instrument mapping.
- Percussion is sent on channel 10 for either synth.

The local MT32-pi configuration inspected during implementation uses
`default_synth = mt32`, `[midi] gpio_baud_rate = 31250`, and
`[mt32emu] midi_channels = standard`. Verify the actual receiver's config.
No reset, channel-remapping or synth-switch SysEx is sent by this program.
A menu choice selects the transmit channel; it does not switch MT32-pi's synth.

References: [MT-32 channel assignment](https://github.com/dwhinham/mt32-pi/wiki/MIDI-channel-assignment),
[SoundFont synthesis and mode selection](https://github.com/dwhinham/mt32-pi/wiki/SoundFont-synthesis).

### Interpreting results

You should hear an A4 note or an ascending C-major scale in the selected
melody mode, and a short percussion pattern with `d`. Exact timbre depends
on ROM/SoundFont and receiver state. The program's "sent" message confirms
UART transmission only: MIDI OUT has no receiver acknowledgement.

If silent, check the receiver synth/channel settings, audio output/volume,
DIN pin numbering and cable, the K4 connection, and the matching bitstream.
Use `s` for LCR/LSR status. Divisor/LCR readback failure reports an initialization
error; a stuck transmitter reports a timeout and returns to the monitor.
A timeout can prevent note-offs from reaching the receiver; use the receiver's
own panic/reset if a note remains sounding. An unmapped UART on an old
bitstream may instead trigger the monitor's bus-error handler.

## Verification status

- The assembly builds into a CRC-protected RT68 image at `$00010000`.
- Historical validation with the original UART: a temporary co-simulation
  ran the assembled program on the TG68K 68000 core
  with the real T16450 VHDL synthesized to Verilog. All 497 bytes matched the
  expected stream for tone/scale/percussion tests, manual panic and exit.
  The wire decoder checked start/data/stop framing with 32-microsecond bit
  sampling, and the testbench checked divisor 50, 8N1, disabled interrupts,
  upper-byte accesses and no THR overwrites while busy.
- Esc cancellation produced an explicit Note Off, then monitor return after
  exit. Forced TX-not-ready and failed-divisor-readback cases also returned
  to the monitor with the expected diagnostic.
- Only the duration counter was accelerated in this temporary testbench;
  CPU and UART clocks were not accelerated. Physical note durations were
  not validated by this simulation.
- On 2026-11-29, the SN7407N prototype connected to FPGA TX pin K4
  successfully drove an MT32-pi, with audible output reported by the user.
  This confirms basic end-to-end MIDI OUT at 31,250 baud, 8N1; individual
  menu cases, General MIDI mode and sustained traffic are not yet recorded
  as hardware-validated.
- EmuTOS BIOS MIDI output and XBIOS `Midiws()` are implemented and merged into
  emutos-ice `master`. The companion C test and SMF-PLAYer playback were
  confirmed on hardware; SMF-PLAYer build Jun 2 1994 works at 640x480 in two
  and four colours.
- On 2026-12-06, MIDI playback worked after replacing the MIDI UART with
  UART16750. Subsequent replacement of the console UART passed console and
  EmuTOS upload/boot checks. A separate MIDI replay check after that final
  two-UART build was not reported. See [UART integration results](serial.md#validation).
- MIDI OUT FIFO support is merged in EmuTOS and playback was confirmed on
  2026-12-11. Extended FIFO stress and MIDI IN receive/IRQ integration remain
  follow-up work. The monitor's 312,500-baud/FIFO changes
  passed an initial EmuTOS upload with CRC acceptance and subsequent user
  confirmation on 2026-12-06; they do not increase MIDI's wire speed.

## Standalone MIDI IN test

`midi_in_test` polls the UART16750 receiver on H3 and prints raw MIDI bytes
in hexadecimal, 16 per line, on the independent serial console. It does not
send or echo MIDI output. The opto-isolated input's logic output must idle
near 3.3 V and pulse toward 0 V; power its logic side from 3.3 V and connect
its logic ground to FPGA ground. Connect that output to H3. Keep the DIN
current-loop side isolated, as in the MT32-pi H11L1 receiver circuit.

The existing UART16750 FPGA bitstream already exposes RX. This polling test
needs no FPGA rebuild, MIDI interrupt routing or EmuTOS receive driver. It
requires the relocated MIDI UART map at `$021C4000`. A disconnected input
must have a defined idle-high level; the interface's external 3.3 V pull-up
provides that when attached. The original internal pull-up may remain enabled
for this test.

Reset into the monitor, then build and upload from the RT68ICE repository:

```sh
make target/app/midi_in_test.bin
python3 tools/serial_load.py --port /dev/ttyACM0 --baud 156250 target/app/midi_in_test.bin
```

Alternatively, use `make serial-load BIN=midi_in_test.bin`. The program runs
at `$00010000`; if auto-run is disabled, enter `run 00010000`. Picocom may
remain open at 156250 baud to display output; do not type during the upload.
Run this monitor application before loading EmuTOS: its load address can
otherwise overwrite live OS data.

Once `Ready` appears, press and release keyboard notes. For example:

```text
90 3C 64 80 3C 00
```

This means channel-1 Note On for middle C at velocity 100, followed by Note
Off. Actual channels and velocities depend on the keyboard. Running status
can omit repeated status bytes; a Note On with velocity zero can mean Note
Off. Active Sensing (`FE`) and MIDI Clock (`F8`) may arrive without any keys
being pressed. The display is a byte dump, not a MIDI message decoder.

Serial-console controls (not keys on the music keyboard):

| Key | Action |
| --- | --- |
| `s` | Show received-byte count, error observations and last sampled LSR, all hex |
| `e` or Esc | Return to the monitor using TRAP #14 |

Initialization selects 31,250 baud/8N1, disables UART interrupts and loopback,
checks divisor/LCR/FIFO readback, and enables/resets the 64-byte RX/TX FIFOs
with FCR `$27` while DLAB is set. Previously queued MIDI input is discarded.
CPU interrupts are masked during the diagnostic and the original SR is
restored on exit. The test leaves the dedicated MIDI UART initialized with
interrupts disabled; the console configuration is unchanged.

`RX ERROR LSR=$xx` flags overrun (`02`), parity (`04`), framing (`08`) or break
(`10`). The counter records observations, not the number of lost bytes.
Check baud, signal polarity, wiring and idle levels if errors occur. The
hex dump is intended for bring-up; console output can delay polling, so it
is not a guaranteed lossless recorder under sustained traffic or errors.
A failed initialization returns to the monitor with a diagnostic; an
unmapped UART on an old bitstream can instead cause a bus error.

Local checks build a CRC-protected monitor image and run the assembled
program on the real translated TG68K 68000 core with modeled UART registers.
All 256 byte values print correctly, line wrapping and status counts match,
an injected overrun is reported, and normal exit and failed-initialization
paths return to the monitor. Register checks cover divisor 50, 8N1, FCR `$27`
with DLAB set, disabled interrupts/loopback, upper-byte MMIO and no MIDI TX.
This simulation does not validate the physical RX pin, UART sampling or FIFO
timing.

On 2026-12-13, the user confirmed end-to-end keyboard reception after
correcting the physical RX connection to H3. The captured stream includes
Active Sensing (`FE`), channel-1 Note On (`90 53 41`) and velocity-zero note
releases using running status (`53 00`), with further notes received and a
successful return to the monitor. No receive-error messages appear in the
supplied successful log. This establishes basic electrical/UART reception;
sustained traffic, overflow tests and interrupt-driven EmuTOS reception
remain follow-ups.

## Interrupt-driven MIDI IN test

`midi_in_irq_test` is separate from the polling diagnostic. It requires the
FPGA to route `midiBus.irq` to CPU interrupt level 2. First build and program
that routing from the `midi-interrupt` branch, for example:

```sh
make rt68ice.bit CPU=68000
make prog CPU=68000
make target/app/midi_in_irq_test.bin
python3 tools/serial_load.py --port /dev/ttyACM0 --baud 156250 target/app/midi_in_irq_test.bin
```

Enter the monitor before uploading. Run before loading EmuTOS, with the
monitor's VBR at zero. Use the same CPU/CACHE_STATS settings for FPGA build
and programming. The test does not build or program the FPGA automatically.
With an older bitstream lacking IRQ routing, initialization can pass but no
bytes will be displayed; use the polling test to distinguish that case from
a wiring problem.

The level-2 handler drains the UART into a 256-byte ring (255 usable slots).
Foreground code prints the queued bytes in hexadecimal. The handler never
prints, preserves its working registers and returns with RTE. It handles
receive-data (`IIR & $0F = $04`), character timeout (`$0C`) and line-status
(`$06`) sources. FCR `$67` enables 64-byte FIFOs with a 16-byte receive
threshold; short note messages and Active Sensing reach the handler via
character timeout, approximately 1.28 ms after reception stops. IER `$05`
enables receive-data/timeout and line-status interrupts; TX interrupts and
loopback stay disabled. No MIDI output is sent.

Press `s` on the serial console to display hexadecimal counters:

- `IRQs`: handler entries; it should increase as the keyboard sends data.
- `Bytes`: bytes read by the handler, including any subsequently dropped.
- `Errors`: observations of UART overrun/parity/framing/break status.
- `Drops`: bytes discarded because the software ring was full. The handler
  still reads RBR in that case, allowing the hardware interrupt to clear.
- `IIR` and `LSR`: last pending interrupt identification and last sampled
  line status. FIFO bits make typical pending IIR values `$E4`, `$EC`, `$E6`.

`e` or Esc masks interrupts, disables the MIDI interrupt source, restores
the previous level-2 vector and entry SR, then returns to the monitor. An
unexpected interrupt source disables MIDI IRQs and reports an error through
the foreground. Initialization failure also restores the saved vector. The
UART remains initialized with interrupts disabled after exit. Level 2 and
higher CPU interrupts are allowed during the test, so use a normal monitor
session, not a running OS with other drivers active.

The raw dump is a diagnostic rather than a lossless MIDI recorder. Long
status output or sustained traffic can fill the software queue; zero drops
and errors should be checked when validating reception. Basic test steps:
play/release notes, check `s` for increasing IRQ/byte counts, exit, then run
the polling test again to check cleanup. Repeat on 68020 after initial
68000 validation. On 2026-12-13, the user confirmed that this
interrupt-driven monitor test works on the board. Subsequently MIDIIN.TOS
also worked through the new EmuTOS BIOS MIDI IN driver, confirming the
application-to-IRQ receive path. Longer stress, overflow injection and
warm-reset playback checks remain follow-ups.

Local validation builds the interrupt application and checks its image
header/CRC. A temporary simulation runs the assembled program on the real
translated TG68K 68000 core with modeled UART registers and level-2 IRQs.
It checks 256 ordered bytes through queue wraparound, receive-data and
character-timeout handling, error/status counts, RTE, and disabled UART
interrupts/restored level-2 vector on both normal exit and failed setup.
This does not validate physical UART sampling or end-to-end FPGA timing.
A blocked-console case additionally receives 512 bytes through interrupts,
fills all 255 software slots and reports exactly 257 drops. It continues
servicing interrupts and returns safely when the console becomes available;
exit may intentionally leave some queued bytes undisplayed.
