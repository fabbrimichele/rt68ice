package rt68ice

import rt68ice.audio.{Audio, Ym2149Device}
import rt68ice.core._
import rt68ice.io._
import rt68ice.memory.{DirectMappedCache, Mem16Bit, SdRam, SdRamDevice}
import rt68ice.timer.{Counter, Timer}
import rt68ice.video.{Gpdi, VgaDevice}
import spinal.core._
import spinal.lib.com.uart.Uart
import spinal.lib.graphic.hdmi.VgaToHdmiEcp5
import spinal.lib.master

import scala.language.postfixOps

//noinspection SpellCheckingInspection
//noinspection TypeAnnotation
//noinspection ScalaWeakerAccess
case class Rt68IceTopLevel(
  romFile: String,
  enableCacheStats: Boolean = false,
  cpuType: M68KType.M68KType = M68KType.M68020
) extends Component {
  val io = new Bundle {
    val led = out Bits(3 bits)
    val leds = out Bits(16 bits)
    val btn_rst = in Bool()
    val dip_switches = in Bits(3 bits)
    val uart = master(Uart())
    val midi = master(Uart())
    val gpdi = master(Gpdi())
    val sdram = master(SdRam())
    val usb1 = master(Usb())
    val usb2 = master(Usb())
    val usb3 = master(Usb())
    val usb4 = master(Usb())
    val sd = master(Spi())
    val flash = master(SpiFlash())
    val audio = Audio()
    val i2c = master(I2c())
  }

  val clockCtrl = ClockCtrl()
  clockCtrl.io.resetButton := io.btn_rst

  clockCtrl.systemCd {
    // Bus Controller
    val bus = new BusController

    // CPU
    val cpu = M68K(cpuType = cpuType)
    cpu.io.ipl := bus.io.ipl
    cpu.io.clockEn := bus.io.clockEn
    cpu.io.busErr := bus.io.busErr
    bus.io.busState := cpu.io.busState
    bus.io.cpuBus <> cpu.io.bus

    // ROM
    val rom = Mem16Bit(sizeInWords = 2048, initFile = Some(romFile), readOnly = true)
    bus.io.romBus <> rom.io.bus

    // RAM
    val ram = Mem16Bit(sizeInWords = 512)
    bus.io.ramBus <> ram.io.bus

    // SDRAM
    val sdRamDevice = SdRamDevice(clockCtrl.sdRamCd)
    sdRamDevice.io.sdRam <> io.sdram

    // Cache
    val cache = DirectMappedCache()
    cache.io.ramBus <> sdRamDevice.io.bus
    cache.io.ramReadLineData := sdRamDevice.io.readLineData
    cache.io.mainBus <> bus.io.sdRamBus

    if (enableCacheStats) {
      val cacheStats = CacheStatsDevice(clockHz = clockCtrl.systemCd.frequency.getValue.toLong)
      cacheStats.io.events := cache.io.events
      cacheStats.io.bus <> bus.io.cacheStatsBus
    } else {
      // Reserve the register window without implementing the profiling counters.
      bus.io.cacheStatsBus.dataIn := 0
      bus.io.cacheStatsBus.irq := False
      bus.io.cacheStatsBus.ready := True
    }

    // Counter
    val counter = Counter()
    bus.io.counterBus <> counter.io.bus

    // Programmable timer
    val timer = Timer()
    bus.io.timerBus <> timer.io.bus

    // PSG (Ym2149) devices
    val psg = Ym2149Device()
    io.audio.left := psg.io.pwmAudio
    io.audio.right := psg.io.pwmAudio
    bus.io.psgBus <> psg.io.bus

    // I2C
    val i2cDevice = I2cDevice()
    io.i2c <> i2cDevice.io.i2c
    bus.io.i2cBus <> i2cDevice.io.bus

    // LED Device
    val ledDevice = LedDevice()
    io.led := ledDevice.io.led
    bus.io.ledBus <> ledDevice.io.bus

    // LED Array Device
    val ledsDevice = LedArrayDevice()
    io.leds := ledsDevice.io.leds
    bus.io.ledsBus <> ledsDevice.io.bus

    // DIP Switches Device
    val dipSwitchesDevice = DipSwitchesDevice()
    dipSwitchesDevice.io.switches := io.dip_switches
    bus.io.dipSwitchesBus <> dipSwitchesDevice.io.bus

    // UART Device
    val uartDevice = Uart16750Device()
    uartDevice.io.uart <> io.uart
    bus.io.uartBus <> uartDevice.io.bus

    // MIDI UART Device
    val midiDevice = Uart16750Device()
    midiDevice.io.uart <> io.midi
    bus.io.midiBus <> midiDevice.io.bus

    // Video Device
    val vgaDevice = VgaDevice(vgaCd = clockCtrl.vgaCd)
    vgaDevice.io.bus <> bus.io.videoBus

    // VGA-HDMI Bridge
    val hdmiBridge = VgaToHdmiEcp5(vgaCd = clockCtrl.vgaCd, hdmiCd = clockCtrl.hdmiCd)
    hdmiBridge.TMDS_red.addTag(crossClockDomain)
    hdmiBridge.TMDS_green.addTag(crossClockDomain)
    hdmiBridge.TMDS_blue.addTag(crossClockDomain)

    hdmiBridge.io.vga <> vgaDevice.io.vga
    io.gpdi.dp := hdmiBridge.io.gpdi_dp
    io.gpdi.dn := hdmiBridge.io.gpdi_dn

    // USB HID Host
    val usbDevice = UsbDevice(usbCd = clockCtrl.usbCd)
    usbDevice.io.usb1 <> io.usb1
    usbDevice.io.usb2 <> io.usb2
    usbDevice.io.usb3 <> io.usb3
    usbDevice.io.usb4 <> io.usb4
    bus.io.usbBus <> usbDevice.io.bus

    // SPI Device (SD card and Flash Mem)
    val spiMaster = SpiMasterDevice(SpiMasterConfig(portCount = 2))
    io.sd <> spiMaster.io.spis(0)
    val flashSpi = spiMaster.io.spis(1)
    io.flash.mosi := flashSpi.mosi
    io.flash.cs := flashSpi.cs
    flashSpi.miso := io.flash.miso

    val flashClock = new Ecp5UsrMclk
    flashClock.io.USRMCLKI := flashSpi.clk
    // Release the dedicated clock pin whenever flash CS is inactive.
    flashClock.io.USRMCLKTS := flashSpi.cs
    bus.io.spiBus <> spiMaster.io.bus
  }

  // Remove io_ prefix
  noIoPrefix()
}

object Rt68IceTopLevelVerilog extends App {
  private val usage = "Usage: Rt68IceTopLevelVerilog " +
    "[--cpu=68000|68020] [--cache-stats=0|1] [--output-dir=PATH]"
  private val options = args.map { argument =>
    argument.split("=", 2) match {
      case Array(key @ ("--cpu" | "--cache-stats" | "--output-dir"), value) => key -> value
      case _ => sys.error(usage)
    }
  }.toMap
  require(options.size == args.length, s"Duplicate option. $usage")

  private val cpuName = options.getOrElse("--cpu", "68020")
  private val cpuType = cpuName match {
    case "68000" => M68KType.M68000
    case "68020" => M68KType.M68020
    case _ => sys.error(s"CPU must be 68000 or 68020. $usage")
  }
  private val enableCacheStats = options.getOrElse("--cache-stats", "0") match {
    case "0" => false
    case "1" => true
    case _ => sys.error(s"Cache stats must be 0 or 1. $usage")
  }
  private val outputDirectory = options.getOrElse("--output-dir", "hw/gen")
  require(outputDirectory.nonEmpty, "Output directory must not be empty")

  println(s"CPU: M$cpuName")
  println(s"Cache profiler: ${if (enableCacheStats) "enabled" else "disabled"}")
  println(s"HDL output: $outputDirectory")
  private val report = Config.spinal.copy(targetDirectory = outputDirectory).generateVerilog(
    Rt68IceTopLevel(romFile = "monitor.hex", enableCacheStats = enableCacheStats, cpuType = cpuType))
  report.mergeRTLSource("mergeRTL")
}
