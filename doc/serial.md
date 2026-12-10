# Serial console and UART16750

Console and MIDI use independent [GHswitt UART16750](https://github.com/GHswitt/uart16750)
instances through `Uart16750Device`. The original T16450 sources remain available
for reference. Console registers are at `$02104000`, MIDI at `$021C4000`, with
upper-byte accesses. See the [source attribution and baud correction](../hw/vhdl/uart16750/README.md).

## Current settings

| Setting | Console | MIDI |
| --- | --- | --- |
| Baud rate | **156,250**, exact divisor **10** at 25 MHz | **31,250**, divisor **50** |
| Framing | 8N1 | 8N1 |
| Monitor FIFO mode | 64-byte RX and TX, FCR `$27` | Disabled by existing MIDI software |
| EmuTOS console FIFO driver | 64-byte RX/TX, RX trigger 16, timeout IRQ handling | MIDI driver unchanged |

The monitor polls RX and consumes queued bytes while validating each image's
CRC. TX FIFO mode is enabled, but monitor character output conservatively
waits for TX empty; it does not batch writes. Initialization selects 64-byte
mode while DLAB is set, then restores 8N1 and disables UART interrupts.
Before RUN or automatic flash boot it drains TX and disables the console
FIFOs for compatibility with earlier EmuTOS drivers. The new EmuTOS driver
re-enables them and inherits the monitor's baud rate. TRAP #14 return and
monitor bus-error recovery restore the monitor setup. Separate serial demo
ROMs retain their 57,600-baud/FIFO-off defaults.

## Build and load

The monitor is embedded in the FPGA ROM. Build and program the updated
bitstream before using the 156,250-baud host defaults:

```sh
make rt68ice.bit
make prog
make serial-open
```

Set SW1 OFF and SW0 OFF to enter the monitor after reset. `make serial-open`
uses picocom; exit with **Ctrl+A, then Ctrl+X**. For boot modes and flash layout,
see [flash boot documentation](spi_flash.md).

From a clean monitor prompt, upload a diagnostic or EmuTOS:

```sh
make serial-load BIN=sdram_test.bin
python3 tools/serial_load.py ../emutos-ice/emutos-rt68ice.img
```

Picocom can remain open at the same speed to display monitor replies. Do not
type during a transfer. The uploader sends `load`, the image, then RUN after
a brief delay. It neither reads nor flushes replies. `--no-run` suppresses RUN.
The progress display reports bytes transmitted, not CRC acceptance: require
`Loading...`, `Done.` and the expected `Loaded at` address in the terminal.
Do not enter LOAD manually before invoking the normal uploader; that command
would then be interpreted as image-header bytes. Reset before retrying after
a failed transfer leaves binary data in the command parser.

Custom baud/raw setup uses one Linux `termios2`/`BOTHER` operation, followed by
a 100 ms settling delay. It does not temporarily select 38,400 baud. The ABI
matches asm-generic Linux termios2, including x86 and ARM. Driver speed readback
checks acceptance of the requested rate, not physical line accuracy. Picocom
and the USB bridge must support the custom rate.

For older bitstreams, explicitly use `--baud 57600` or `--baud 312500`, as
appropriate. Changing the host option alone does not change the FPGA rate.
The Makefile equivalent is `SERIAL_BAUD=57600` or `SERIAL_BAUD=312500`.

## Power cycles and image versions

**`make prog` programs FPGA SRAM; serial upload loads EmuTOS into RAM. Both
are lost on power-off.** Flash may still contain older FPGA/EmuTOS versions.
This caused a later XYZ startup failure after moving the SD card to the PC.
After power-cycling, reload the tested versions before repeating the test:

```sh
cd ~/rt68ice
make prog
python3 tools/serial_load.py ~/emutos-ice/emutos-rt68ice.img
```

Permanent flash installation is separate work; see the flash documentation.
These tests did not establish that the current versions were installed in flash.

## XYZ / ZMODEM testing

Use EmuTOS built with `RT68ICE_DEFS=-DCONF_SERIAL_CONSOLE=0` so serial input
enters the RS232 IOREC instead of the console keyboard queue. Clean when
switching that build option to avoid mixing differently configured objects.
Operate EmuTOS using the USB keyboard/display.

Generate the test file in a persistent folder, before starting XYZ:

```sh
mkdir -p ~/uart-test
dd if=/dev/urandom of=~/uart-test/FIFOTEST.BIN bs=1024 count=256
sha256sum ~/uart-test/FIFOTEST.BIN
```

Remove the earlier destination test file, restart XYZ in receive mode, and
close picocom. ZMODEM needs to read protocol replies; a separate terminal
would compete for them. Configure the port explicitly because terminal exit
can restore old baud/line settings, then send using the original `sz -b -e`
options (no added window or packet limits):

```sh
python3 - <<'PYCODE'
import os, subprocess, sys
sys.path.insert(0, os.path.expanduser("~/rt68ice/tools"))
from serial_load import configure_serial
filename = os.path.expanduser("~/uart-test/FIFOTEST.BIN")
if not os.path.isfile(filename):
    raise SystemExit("Create ~/uart-test/FIFOTEST.BIN before starting XYZ")
with open("/dev/ttyACM0", "r+b", buffering=0) as port:
    configure_serial(port.fileno(), 156250)
    subprocess.run(["sz", "-b", "-e", filename],
                   stdin=port, stdout=port, check=True)
PYCODE
```

Require completion on both ends without timeout/cancellation or a skipped-file
message, then safely move the SD card to Linux and compare:

```sh
sha256sum ~/uart-test/FIFOTEST.BIN
sha256sum /run/media/michele/EMUTOS/FIFOTEST.BIN
```

The received file must have 262,144 bytes and a matching hash. Reload the
FPGA/EmuTOS versions after power-off before another board test.

## UART bus-direction correction

UART16750 detects transfer-ending edges. Feeding it the bus controller's
pulsed `gatedWrite` while driving RD as its inverse could create unintended
reads during TX, consuming queued RX bytes at shared register address zero.
Console and MIDI now receive stable CPU write direction for the whole access.
Chip select is qualified with the upper-byte strobe (`sel && uds`), preventing
idle-address and lower-byte cycles from acknowledging UART operations. Other
pulsed-write devices, addresses and CPU wait policy are unchanged.

## Validation

Final reported board checks on **2026-12-10**, at **156,250 baud**:

- **Four consecutive EmuTOS monitor uploads succeeded** after the host startup
  adjustment. The uploader retained write-only send-delay-run behaviour.
- Console operation passed with the new EmuTOS FIFO driver.
- **Two 256 KiB XYZ transfers completed on both ends and matched SHA-256**:
  `c20b55f01c3ee2e174e5b9c67b757286d4cca2674c5f6f765c2ff58276aabcba`.
- A subsequent startup failure was traced to older flashed versions being
  booted after power-off; reloading the tested versions restored operation.

Local checks during implementation:

- Firmware/apps assembly, Scala compilation and top-level HDL elaboration.
- Existing BusController regression: READY, BERR, address isolation, interrupt
  priority and stable write direction throughout console/MIDI accesses.
- Temporary GHDL negative control reproduced RX-byte loss during a TX write
  with the old mapping; the corrected mapping preserved queued RX bytes.
- UART simulation at divisor 10: 64-byte RX/TX order and serial timing,
  FIFO-off handoff and short-burst receive-timeout interrupts.
- Linux PTY tests: atomic custom raw/baud setup without intermediate speed,
  exact EmuTOS image transmission, terminal ownership of replies, automatic
  RUN without acknowledgement and `--no-run` (plus the 57,600-baud override).
- Temporary compiled-monitor simulation using the production CPU, bus, UART
  and cache accepted three LOAD commands and CRC-protected images. External
  SDRAM was modelled; boot-cancellation and full-board timing were not covered.

Earlier tests at 312,500 baud included an initially successful upload, later
command/transfer failures, and a 256 KiB file with correct hash but failed
protocol completion. Reducing the rate, correcting bus timing, fixing host
startup and reloading current versions were not isolated as independent board
experiments; do not attribute every earlier failure to a single cause.

The final checks establish the tested monitor and XYZ paths. Longer soak,
overflow/error injection, mixed peripheral load, warm-reset and flash-boot
checks remain useful. MIDI FIFO support is still follow-up work. No precise
end-to-end upload timing was recorded; nominal 8N1 wire capacity is 15,625
bytes/s, about 2.71 times the previous 57,600-baud setting.

### Earlier two-UART build resource baseline

Before the later baud/bus changes, the two-UART 68020 build reported
21,606/24,288 TRELLIS_COMB, 5,913 TRELLIS_FF, 54/56 DP16KD, 11/28 MULT18X18D
and 88 TRELLIS_RAMW. System Fmax was 28.27 MHz against 25 MHz; SDRAM 90.56
against 50, USB 73.19 against 12, HDMI 269.54 against 125, VGA 44.19 against
25 and reference input 190.19 against 25. These are historical figures, not
resource/timing measurements of the final corrected bitstream. Passing those
per-clock checks did not establish complete timing/CDC sign-off.
