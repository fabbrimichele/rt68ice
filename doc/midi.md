# MIDI OUT bring-up

The independent MIDI UART uses `Uart16750Device` and the GHswitt UART16750
core at `$021C4000-$021C7FFF`, replacing the original T16450 instance.
The monitor console uses its independent UART at 312500 baud. MIDI uses 31,250 baud,
8N1, with divisor 50 at the 25 MHz system clock (DLL=$32, DLM=$00).
The [local baud-generator fix](../hw/vhdl/uart16750/README.md#local-baud-divisor-compatibility-fix)
preserves that divisor. The MIDI test and current EmuTOS MIDI driver leave
MIDI FIFOs disabled and use THRE polling. The monitor console's 64-byte FIFO
and faster baud are independent of MIDI; see [serial configuration](serial.md#faster-monitor-and-64-byte-fifos).

## Hardware

Use the [SN7407N interface schematic and wiring notes](../hw/kicad/midi-out/README.md).
The current LPF assigns `midi_txd` to FPGA pin K4 and `midi_rxd` to H3, with
an RX pull-up for OUT-only testing. Connect K4 to the interface's UART TX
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
python3 tools/serial_load.py --port /dev/ttyACM0 --baud 312500 target/app/midi_out_test.bin
```

Enter the monitor first. Picocom may remain open at the same baud rate to
display replies; do not type during the upload.
The script loads at `$00010000` and starts the test. Use the terminal
at 312500 baud for the menu. Alternatively, `make serial-load BIN=midi_out_test.bin`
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
  two-UART build was not reported. See [UART integration results](serial.md#uart16750-integration-2026-12-06).
- MIDI FIFO enablement, sustained FIFO traffic and MIDI IN electrical/receive
  integration remain follow-up work. The monitor's 312,500-baud/FIFO changes
  passed an initial EmuTOS upload with CRC acceptance and subsequent user
  confirmation on 2026-12-06; they do not increase MIDI's wire speed.
