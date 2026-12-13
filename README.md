# rt68ice
RT68 IceSugar Pro version

## CPU configuration

The `cpu-68020` evaluation uses TG68K in 68020 mode at 25 MHz, with the same
16-bit external bus and no FPU or MMU. Reported board checks confirm EmuTOS
M68020 boot, six clean YAART passes, SD text-file writes and program/MIDI reads,
MIDI playback and reset. The matched GCC 4.6.4 CoreMark pair validates and shows
about 18% higher throughput when compiled for 68020 on the same core; existing
68000 code does not show a substantial CPU-mode speedup. See the
[CPU configuration, limitations and hardware results](doc/cpu-68020.md).
Select the CPU at build time; **68020 remains the default**:

```sh
make rt68ice.bit CPU=68000
make prog CPU=68000
# Return to the 68020 configuration:
make rt68ice.bit CPU=68020
make prog CPU=68020
```

`CACHE_STATS=0|1` can be combined with either CPU. Hardware outputs are isolated
under `target/fpga/cpu68000-stats0/`, `cpu68020-stats0/`, and the corresponding
`stats1` directories. Generated HDL is in each directory's `hdl/` subdirectory.
The familiar `rt68ice.bit`, `.config` and `.json` Make targets are aliases;
**they do not update shared files at the repository root**. Use `make prog`
or `make prog-flash` with the same CPU/profiler parameters as the build. Both
programming targets build the selected configuration if needed and use its
bitstream, never a legacy root-level file. `make clean` removes all variants.

GNU Make **4.3 or newer** is required for grouped HDL outputs. Repeated unchanged
builds reuse generated HDL, synthesis and routing results; changing a CPU or
profiler option selects that configuration's own outputs. Firmware ROM is
shared because it uses 68000-compatible code. Run separate configuration builds
sequentially within one checkout; sbt/compiler and firmware intermediates remain
shared.

The existing EmuTOS image detects either CPU without an OS rebuild. Programs
compiled specifically for 68020, such as `CM020.TOS`, require that CPU mode.
A user-reported 68000 bitstream build took approximately 2 minutes, compared
with 38 minutes for the previous 68020 build (about 19 times faster). These are
observed development builds, not a controlled timing comparison.

## SDRAM cache

The design includes an 8 KiB unified direct-mapped cache with 1,024 four-word
lines and SDRAM burst read fills. Writes are write-through with no write
allocation: a write hit updates the selected cached word or byte(s), while a
write miss preserves existing lines. A single-entry posted-write buffer
releases the CPU after the cache lookup/update while SDRAM finishes the write.
Cache read hits can proceed; another write or a read miss waits for the entry
to drain. Requests and responses remain registered at 25/50 MHz system/SDRAM
clocks, and SDRAM inputs use dedicated IOLOGIC registers.

The posted-write implementation completed six clean YAARTTT passes in 23:51
on a retry and three validated CoreMark runs averaging **15.170670 iterations/s**.
That is **6.0%** higher CoreMark throughput than the preceding unbuffered
write-through cache and **116.3%** above uncached (**2.16x**). YAART's first
four passes are **8.6% faster**. One earlier run rebooted during pass five;
the cause remains unresolved. See the
[complete performance progression](doc/validation.md#cache-performance-progression)
and [posted-write validation](doc/validation.md#single-entry-posted-write-buffer-validation-2026-11-18).
Hardware tests do not establish complete external timing closure.

Cache validity is now stored in the existing block RAM, saving 2,484 logic
cells and 1,014 flip-flops without additional block RAM. Reported board tests
passed all SDRAM diagnostics and four complete YAART passes; one CoreMark run
validated at 15.163002 iterations/s, consistent with the previous baseline.
See [RAM-backed validity validation](doc/validation.md#ram-backed-cache-validity-hardware-validation-2026-12-06).

The [cache profiler](doc/cache-stats.md) is disabled by default
(`CACHE_STATS=0`). Build with `make rt68ice.bit CACHE_STATS=1` to include
its registers for use with `CACHSTAT.TOS`. Profiler-enabled builds provide atomic
snapshots of hits, misses, writes, elapsed time and read/write stall cycles.
The write RAM-wait counter has a documented limitation with posted writes;
it does not measure background write duration.

## MIDI IN and OUT

An independent UART16750 instance provides MIDI OUT at 31,250 baud through an SN7407N
interface. The standalone [MT32-pi / General MIDI test](doc/midi.md) provides
tones, scales, percussion, UART status and panic messages. Serial framing and
program behavior passed co-simulation with the original T16450 core. MIDI OUT through the SN7407N interface
to an MT32-pi was confirmed on hardware on 2026-11-29.
EmuTOS BIOS MIDI output and XBIOS `Midiws()` support are implemented and
hardware-tested, including SMF-PLAYer playback. UART16750 MIDI playback was
confirmed on 2026-12-06; EmuTOS FIFO output playback was confirmed on
2026-12-11. MIDI IN uses H3, an opto-isolated 3.3 V receiver and CPU level 2.
On 2026-12-13, the user confirmed both standalone polling/interrupt monitor
tests and MIDIIN.TOS using the new EmuTOS BIOS receive driver. See the
[interrupt test](doc/midi.md#interrupt-driven-midi-in-test) and
[BIOS input diagnostic](https://github.com/fabbrimichele/emutos-apps/tree/main/rt68ice/midiin).
Extended traffic/reset checks and direct Atari ACIA/MFP compatibility remain
follow-ups. See [serial configuration](doc/serial.md) for the independent monitor
console speed and FIFO settings.

## RTC

The [DS1302 RTC](doc/ds1302.md) interface has been replaced with generic I²C
for the DS3231. The matching RTC driver is merged into emutos-ice `master`
([PR #20](https://github.com/fabbrimichele/emutos-ice/pull/20)); boot-time reads,
clock setting and reset/power-cycle retention were confirmed on hardware on
2026-11-28. See the [module reference, wiring, assembly diagnostics and
vendor images](doc/ds3231.md). The standalone diagnostic and setter use the
monitor UART. Older DS1302 EmuTOS images are incompatible with this interface.

## Reset button

The active-low reset button must remain pressed for 10 ms after synchronization
before resetting the system. Reset remains asserted while held and for 20 ms
after release. Power-on reset and PLL-lock reset requests remain independent
of button qualification. See [reset timing and tests](doc/reset.md).

## Memory Layout
See the generated [System Memory Layout](./doc/memory_layout.md).

The device block has moved above 32 MiB: framebuffer `$02000000`, I/O
`$02100000`, and boot ROM `$021C0000`, preserving relative register offsets.
SDRAM now covers `$00000000–$01FFFFFF` (32 MiB), with the boot-vector and
1 KiB fast-RAM overlays preserved. The standalone full-range RAM, alias and
boundary tests passed on the board; see [SDRAM validation](doc/sdram.md#standalone-32-mib-ram-test).
The companion emutos-ice image now loads at `$01F80000`, reserving the top
512 KiB and configuring 31.5 MiB contiguous ST-RAM. The monitor accepts images
through the 32 MiB SDRAM limit; this requires the matching rebuilt bitstream.
Board testing confirmed the new monitor/image boots with 31.5 MiB ST-RAM;
YAARTTT completed six full expanded-range passes with zero errors, and one
CoreMark run validated at 15.180265 iterations/sec. Images and external utilities using the
old device addresses are incompatible with this map.
See [device relocation and migration](doc/memory-map-relocation.md).

The [CPU upper-address regression](doc/cpu-upper-address.md) verifies accesses
with bits 24 and 25 set in the real core's 68000 mode, including instruction
fetches above 32 MiB. It is groundwork for a larger memory map; the production
SDRAM window remains unchanged.

See [onboard SPI flash](./doc/spi_flash.md) for the SD/flash device ports,
flash pin assignments, and SPI register selection.

## How to Install
1. **Install OSS CAD Suite:** follow the official [installation instructions](https://github.com/yosyshq/oss-cad-suite-build#installation).
2. **Configure openFPGALoader:** (Refer to the [install guide](https://trabucayre.github.io/openFPGALoader/guide/install.html#udev-rules) for more details)
    1. Download [99-openfpgaloader.rules](https://github.com/trabucayre/openFPGALoader/blob/master/99-openfpgaloader.rules) and save it to `/etc/udev/rules.d`
    2. Append the following lines to `/etc/udev/rules.d/99-openfpgaloader.rules` (see [issue #398](https://github.com/trabucayre/openFPGALoader/issues/398#issue-1962212397))
       ```sh
       # IceSugar-Pro
       ATTRS{idVendor}=="1d50", ATTRS{idProduct}=="602b", MODE="664", GROUP="plugdev", TAG+="uaccess"```
       ```
    3. Unplug and plug the board.
3. **Test the Board:** Run the following command to verify the connection:
   ```sh
    $ openFPGALoader -c cmsisdap --vid=0x1d50 --pid=0x602b --detect
    ```

## How to Build
Depending on your Linux configuration you might need to run `enable-oss-cad.sh` to set
the OSS CAD environment variables.

To run the testbench:
```
sbt "runMain rt68ice.memory.DirectMappedCacheSim"
```
To generate the Verilog:
```sh
sbt "runMain rt68ice.Rt68IceTopLevelVerilog"
```
To generate the bit stream:
```sh
make
```
To load to the FPGA the bit stream:
```sh
make prog
```
To load to the FLASH (permanent) the bit stream:
```sh
make prog-flash
```
To view the simulation wave form:
1. Run the simulation
2. ```
   make view-wave
   ```
