# TODOs

## Completed features

- **Keyboard-triggered reset (2026-11-24).** Implemented and merged into
  emutos-ice `master`; the user confirmed it works on the board. The reset
  path waits for Ctrl, Alt, right Shift and Delete to be released, preserving
  normal boot options. Temporary welcome overrides were removed: warm reset
  has no welcome delay; cold reset uses the standard three-second countdown.
  No FPGA change is required. See the
  [EmuTOS reset documentation](https://github.com/fabbrimichele/emutos-ice/blob/master/readme-rt68ice.md#reset-button-and-boot-switches).

- **DS3231 integration (2026-11-28).** The generic I²C FPGA interface and
  matching EmuTOS RTC driver are merged into their default branches.
  Standalone date/time read/write, temperature and battery-retention tests
  passed; the user also confirmed EmuTOS boot-time reads, clock setting and
  reset/power-cycle checks. Wiring uses VCC, GND, SCL and SDA. Alarms/SQW,
  32K output, an EmuTOS temperature API and the module's EEPROM remain deferred.
  See the [module reference and validation results](ds3231.md).

- **MIDI OUT (2026-11-29).** The independent UART (now UART16750), SN7407N output
  interface and standalone monitor test are implemented and merged into
  RT68ICE `main`. EmuTOS BIOS output and XBIOS `Midiws()` support are merged
  into emutos-ice `master`; the companion C test is merged into emutos-apps
  `main`. The user confirmed both tests work with the MT32-pi. SMF-PLAYer
  (build Jun 2 1994) also plays MIDI successfully at 640x480 in 2 and 4 colours.
  See the [MIDI OUT test documentation](midi.md),
  [SN7407N schematic](../hw/kicad/midi-out/README.md) and
  [EmuTOS software compatibility list](https://github.com/fabbrimichele/emutos-ice/blob/master/doc/software-compatibility.md).

- **MIDI IN (2026-12-13).** The opto-isolated receiver on H3, UART16750
  level-2 routing, polling and interrupt-driven monitor diagnostics, EmuTOS
  FIFO/BIOS input driver and MIDIIN.TOS companion diagnostic are implemented.
  The user confirmed both monitor reception and MIDIIN.TOS on EmuTOS. The
  matching changes are prepared in the three repositories for merging.
  See [MIDI IN tests](midi.md#standalone-midi-in-test). Extended sustained
  traffic, overflow/error injection and mixed-activity/reset checks remain
  follow-ups. Direct Atari ACIA/MFP compatibility is separate work.

## Planned features

Suggested order; keep each feature in a separate branch.

1. **Evaluate 68020 mode.** Evaluation on `cpu-68020` now includes the optional
   profiler and RAM-backed cache validity from `main`. CPU smoke tests and the
   cache regression pass. The complete candidate fits at 20,922/24,288 logic
   cells and passes system timing at 26.97 MHz against 25 MHz. See
   [configuration, simulations and hardware results](cpu-68020.md).
   Hardware checks on 2026-12-06 confirm EmuTOS M68020 boot, six clean YAART
   passes, SD text-file writes/program and MIDI reads, MIDI playback and reset.
   All CoreMark runs validate; the matched GCC 4.6.4 68020-targeted build is
   about 18% faster than the 68000-targeted build on the same 68020 core.
   Broader compatibility and repeated performance checks remain useful; keep
   the 68000 fallback and headroom for SDRAM video. CPU selection is now
   `CPU=68000|68020` (default 68020), with separate CPU/profiler build outputs.
   The user reported a successful 68000 bitstream build in approximately
   2 minutes versus 38 minutes for the previous 68020 build (2026-12-11;
   not a controlled comparison). EmuTOS 68000 boot was confirmed after the
   exception-frame initialization fix on 2026-12-11. The external data bus
   remains 16 bits.
2. **Extend UART16750 validation.** Console
   and MIDI core replacement, monitor 64-byte FIFOs, stable bus direction and
   upper-byte access qualification are implemented. The monitor/host default
   is 156,250 baud (divisor 10). On 2026-12-10, four consecutive monitor uploads
   passed, and the EmuTOS `console-uart-fifo` driver completed two 256 KiB XYZ
   transfers with matching SHA-256 and completion on both ends. See
   [serial setup and validation](serial.md#validation).
   Keep longer stress, overflow/error injection, mixed-peripheral, warm-reset
   and flash-boot checks as follow-ups. EmuTOS MIDI FIFO output and MIDI IN
   receive/IRQ integration are implemented; basic playback and BIOS reception
   have been confirmed on hardware. Defer the third UART to
   preserve resources for SDRAM video; the MIDI UART can serve MIDI IN and OUT.
   SRAM FPGA programming and serial-loaded EmuTOS do not survive power-off:
   reload both tested versions before repeating tests after checking the SD
   card on the PC. A later startup failure was resolved this way.
3. **Test FreeMiNT.** Start with a minimal 68000-compatible setup using the
   existing EmuTOS services, without Atari-specific hardware drivers. Verify
   machine detection, timer scheduling, keyboard, storage and memory handling.
   This can be attempted before 68020 mode; MMU memory protection is unavailable.
4. **Add chunky video and port Doom.** Add a 320x240, 8-bit indexed-colour
   mode using the existing FPGA framebuffer. Start with a silent doomgeneric
   EmuTOS port, WAD loading, keyboard input, palette updates and a 320x200 game
   image. Measure a repeatable timedemo before choosing optimizations; neither
   a particular frame rate nor 68020 speedup is established yet.
5. **Optionally move VRAM to SDRAM.** Add SDRAM arbitration, scanout buffering,
   clock-domain handling and a policy ensuring video sees completed CPU writes.
   Validate one fixed mode before adding programmable framebuffer addresses
   and switching buffers at vertical blank. Preserve the FPGA framebuffer as
   a bring-up fallback where resources permit. Double buffering needs software
   support; it is not automatically enabled for the desktop.
6. **Add PCM audio playback.** Implement timed PCM sample playback for WAV
   files and sampled effects, with software parsing the WAV header and
   supplying supported PCM data. Start with one fixed sample format/rate
   and the existing delta-sigma output; consider an I2S stereo DAC later.
   Add an SDRAM DMA reader and a small FIFO so the CPU need not feed every
   sample. Reuse SDRAM arbitration from the video work where practical, and
   define buffer addresses/lengths, sample rate, start/stop, completion and
   underrun reporting. Validate sample timing, buffer boundaries, underruns,
   repeated playback and concurrent video/SD activity. Doom sound and broader
   audio API compatibility can follow basic playback.
7. **Add a standalone Forth environment.** Port a 68000-compatible Forth and
   provide serial-console input/output. Allow selection of monitor, Forth or
   EmuTOS at boot; alternatively, start Forth from the monitor as a loadable
   program before adding a boot selector. Define its load address and memory
   layout, and verify interactive use and a safe return to the monitor or reset.

## Engineering work

- Investigate the consistently longer FPGA builds after the 32 MiB expansion.
  Compare synthesis, placement and routing times, resource usage and routing
  iterations against the previous design with identical tool settings/seeds.
- Complete timing and clock-domain-crossing checks, particularly the related
  CPU/SDRAM clocks and external SDRAM interface. Passing per-clock frequency
  reports alone do not establish complete timing/CDC sign-off.

## Build
- Give ecpdap a try, it should be much faster than openFPGALoader (it's not faster)
## Monitor
- In case of bus error, print all registers (DONE)




## SystemVerilog how to

Option 1: Try the Yosys SystemVerilog flag
Keep the file as .sv (or .v, it doesn't matter as long as the flag is present) and tell Yosys to explicitly parse it as SystemVerilog using the -sv flag in your Makefile:

Makefile
rt68ice.json: rt68ice.v hw/verilog/sdram.sv
yosys -p 'read_verilog -sv hw/verilog/sdram.sv; read_verilog rt68ice.v; synth_ecp5 -top TopLevelName -json rt68ice.json'
Note: Depending on your exact Yosys version, the built-in -sv parser can sometimes still struggle with typedef struct when passing them through functions. If it works, great. If it throws a syntax error on the struct, move to Option 2.

Option 2: Use sv2v (The Robust Open-Source Route)
If Yosys fails to parse the file, the standard practice in the open-source FPGA toolchain is to use a pre-processor to convert SystemVerilog down to Verilog-2001 before handing it to Yosys.

You can grab the sv2v tool (usually available via standard package managers or as a pre-compiled binary for Linux) and update your Makefile to perform the translation on the fly:

Makefile
## Convert SV to V, then synthesize
```
rt68ice.json: rt68ice.v hw/verilog/sdram.sv
sv2v hw/verilog/sdram.sv > hw/verilog/sdram_converted.v
yosys -p 'read_verilog hw/verilog/sdram_converted.v rt68ice.v; synth_ecp5 -top TopLevelName -json rt68ice.json'
```
If you go this route, you would leave addRTLPath("hw/verilog/sdram.v") pointing to the converted .v file in your SpinalHDL blackbox definition, or simply let SpinalHDL generate the wrapper and handle the converted file exclusively in the Makefile.

### Converted to SpinalHDL
I converted the sdram module from system verilog to SpinalHDL using codex, and it worked.