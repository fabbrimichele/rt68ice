package rt68ice.core

import rt68ice.util.MemoryMapReporter.saveMemoryLayout
import spinal.core._
import spinal.lib._
import spinal.lib.bus.misc.{MaskMapping, SizeMapping}

import scala.language.postfixOps

//noinspection TypeAnnotation
//noinspection ScalaWeakerAccess
case class BusController() extends Component {
  val io = new Bundle {
    // Master Interface (from CPU)
    val cpuBus    = slave(M68KBus())
    val busState	= in Bits(2 bits)  // 00-> fetch code 10->read data 11->write data 01->no memaccess
    val clockEn   = out Bool()
    val busErr    = out Bool()
    val ipl       = out Bits(3 bits)

    // Slave buses
    val romBus          = master(M68KDeviceBus())
    val ramBus          = master(M68KDeviceBus())
    val ledBus          = master(M68KDeviceBus())
    val uartBus         = master(M68KDeviceBus())
    val midiBus         = master(M68KDeviceBus())
    val videoBus        = master(M68KVideoBus())
    val sdRamBus        = master(M68KDeviceBus())
    val counterBus      = master(M68KDeviceBus())
    val ledsBus         = master(M68KDeviceBus())
    val dipSwitchesBus  = master(M68KDeviceBus())
    val cacheStatsBus   = master(M68KDeviceBus())
    val usbBus          = master(M68KDeviceBus())
    val timerBus        = master(M68KDeviceBus())
    val spiBus          = master(M68KDeviceBus())
    val psgBus          = master(M68KDeviceBus())
    val i2cBus          = master(M68KDeviceBus())
    //val ds1302Bus       = master(M68KDeviceBus())
  }

  // ---------------------------
  //     Bus Synchronization
  // ---------------------------

  // The Wait-State Register
  // This keeps track of whether we are currently in the middle of a pause
  val isWaiting = RegInit(False)

  // IMPORTANT: Gate the External Write signal
  // Only allow 'io.wr' to be seen by the memory when isWaiting is True.
  // This ensures write happens on the SECOND clock cycle, after the
  // CPU has had time to stabilize the data and address.
  val gatedWrite = io.cpuBus.wr  && isWaiting

  // Handle memory sync access
  // Disable the CPU for one clock cycle when accessing memory
  // Detect if the CPU is trying to use the bus
  // We pause for Fetch (00), Data Read (10), and Data Write (11)
  val memoryCycle = io.busState === B"00" ||
    io.busState === B"10" ||
    io.busState === B"11"
  val busActive = memoryCycle && !io.sdRamBus.sel

  // TG68K keeps driving its address output between transfers and may expose
  // a post-incremented address before the next transfer begins. BERR is only
  // meaningful while at least one data strobe qualifies a real bus transfer.
  val cpuTransferActive = memoryCycle && (io.cpuBus.uds || io.cpuBus.lds)

  val standardCycleReady = Bool()

  // The Handshake Logic
  when(busActive && !isWaiting) {
    // A bus cycle just started.
    // Pull the brake (clkEnable = Low) and set the flag.
    standardCycleReady := False
    isWaiting := True
  } otherwise {
    // Either the bus is idle (01), or we already finished our 1-cycle wait.
    // Release the brake.
    standardCycleReady := True
    isWaiting := False
  }

  // ------------------------
  //    Interrupts
  // ------------------------
  // Only autovectors are used for interrupts
  // IPL is active low
  when(io.usbBus.irq) {
    io.ipl := B"001"        // bitwise not 6
  } elsewhen io.timerBus.irq {
    io.ipl := B"010"        // bitwise not 5
  } elsewhen io.videoBus.irq {
    io.ipl := B"011"        // bitwise not 4
  } elsewhen io.uartBus.irq {
    io.ipl := B"100"        // bitwise not 3
  } elsewhen io.midiBus.irq {
    io.ipl := B"101"        // bitwise not 2
  } otherwise {
    io.ipl := B"111"        // bitwise not 0
  }

  // ------------------------
  //    Address Decoding
  // ------------------------
  // Preserve RTC data-cycle qualification formerly wired in the top level.
  //val ds1302AddressSelected = Bool()
  //io.ds1302Bus.sel := ds1302AddressSelected &&
  //  ((io.busState === B"10") || (io.busState === B"11"))

  // Default assignments
  io.ramBus.sel := False
  io.romBus.sel := False
  io.ledBus.sel := False
  io.uartBus.sel := False
  io.midiBus.sel := False
  io.videoBus.palSel := False
  io.videoBus.ctrlSel := False
  io.counterBus.sel := False
  io.ledsBus.sel := False
  io.dipSwitchesBus.sel := False
  io.cacheStatsBus.sel := False
  io.usbBus.sel := False
  io.timerBus.sel := False
  io.spiBus.sel := False
  io.psgBus.sel := False
  io.i2cBus.sel := False
  //ds1302AddressSelected := False
  io.videoBus.fbSel := False
  io.sdRamBus.sel := False
  io.busErr := False

  // Address Bitmask Definitions
  // TG68K emits a CPU-space interrupt-acknowledge read at $FFFFFFF2-$FFFFFFFE.
  // Autovector mode generates the vector internally, so this cycle only needs
  // to complete without raising BERR; the default bus input value of zero is
  // ignored by the CPU.
  val interruptAckMapping = MaskMapping(0xFFFFFFF0L, 0xFFFFFFF0L)
  // Boot vectors look at the absolute first 8 bytes via a 3-bit wildcard mask
  val bootMapping         = MaskMapping(0x00000000L, 0xFFFFFFF8L)
  val ramMapping          = SizeMapping(0x00000000L, 1 KiB)   // $00000000 - $000003FF, overlays SDRAM
  val sdRamMapping        = SizeMapping(0x00000000L, 32 MiB)  // $00000000 - $01FFFFFF
  val vidFbMapping        = SizeMapping(0x02000000L, 128 KiB) // $02000000 - $0201FFFF; first 75 KiB used
  val ledMapping          = SizeMapping(0x02100000L, 16 KiB)  // $02100000 - $02103FFF
  val uartMapping         = SizeMapping(0x02104000L, 16 KiB)  // $02104000 - $02107FFF
  val vidPalMapping       = SizeMapping(0x02108000L, 16 KiB)  // $02108000 - $0210BFFF
  val vidCtrlMapping      = SizeMapping(0x0210C000L, 16 KiB)  // $0210C000 - $0210FFFF
  val counterMapping      = SizeMapping(0x02110000L, 16 KiB)  // $02110000 - $02113FFF
  val ledsMapping         = SizeMapping(0x02114000L, 16 KiB)  // $02114000 - $02117FFF
  val usbMapping          = SizeMapping(0x02118000L, 16 KiB)  // $02118000 - $0211BFFF
  val timerMapping        = SizeMapping(0x0211C000L, 16 KiB)  // $0211C000 - $0211FFFF
  val spiMapping          = SizeMapping(0x02120000L, 16 KiB)  // $02120000 - $02123FFF
  val psgMapping          = SizeMapping(0x02124000L, 16 KiB)  // $02124000 - $02127FFF
  val i2cMapping          = SizeMapping(0x02128000L, 16 KiB)  // $02128000 - $0212BFFF
  val dipSwitchesMapping  = SizeMapping(0x0212C000L, 16 KiB)  // $0212C000 - $0212FFFF
  val cacheStatsMapping   = SizeMapping(0x02130000L, 16 KiB)  // $02130000 - $02133FFF
  val romMapping          = SizeMapping(0x021C0000L, 16 KiB)  // $021C0000 - $021C3FFF
  val midiMapping         = SizeMapping(0x021C4000L, 16 KiB)  // $021C4000 - $021C7FFF

  saveMemoryLayout(
    "doc/memory_layout.md",
    "BOOT VECTORS" -> bootMapping,
    "FAST RAM" -> ramMapping,
    "SDRAM 32MB" -> sdRamMapping,
    "VIDEO FB" -> vidFbMapping,
    "LED PERIPH" -> ledMapping,
    "UART PERIPH" -> uartMapping,
    "VIDEO PALETTE" -> vidPalMapping,
    "VIDEO CONTROL" -> vidCtrlMapping,
    "COUNTER" -> counterMapping,
    "LED_ARRAY" -> ledsMapping,
    "USB HID HOST" -> usbMapping,
    "TIMER" -> timerMapping,
    "SPI" -> spiMapping,
    "PSG" -> psgMapping,
    "I2C" -> i2cMapping,
    "DIP SWITCHES" -> dipSwitchesMapping,
    "MIDI" -> midiMapping,
    "CACHE STATS" -> cacheStatsMapping,
    "MAIN ROM" -> romMapping,
  )

  // Decoder Execution Logic
  val address = io.cpuBus.address.asUInt
  when(interruptAckMapping.hit(address)) {
    io.busErr := False
  } elsewhen bootMapping.hit(address) {
    io.romBus.sel := True
  } elsewhen ramMapping.hit(address) {
    io.ramBus.sel := True
  } elsewhen sdRamMapping.hit(address) {
    io.sdRamBus.sel := True
  } elsewhen romMapping.hit(address) {
    io.romBus.sel := True
  } elsewhen ledMapping.hit(address) {
    io.ledBus.sel := True
  } elsewhen uartMapping.hit(address) {
    io.uartBus.sel := True
  } elsewhen midiMapping.hit(address) {
    io.midiBus.sel := True
  } elsewhen vidPalMapping .hit(address) {
    io.videoBus.palSel := True
  } elsewhen vidCtrlMapping .hit(address) {
    io.videoBus.ctrlSel := True
  } elsewhen vidFbMapping.hit(address) {
    io.videoBus.fbSel := True
  } elsewhen counterMapping.hit(address) {
    io.counterBus.sel := True
  } elsewhen ledsMapping.hit(address) {
    io.ledsBus.sel := True
  } elsewhen dipSwitchesMapping.hit(address) {
    io.dipSwitchesBus.sel := True
  } elsewhen cacheStatsMapping.hit(address) {
    io.cacheStatsBus.sel := True
  } elsewhen usbMapping.hit(address) {
    io.usbBus.sel := True
  } elsewhen timerMapping.hit(address) {
    io.timerBus.sel := True
  } elsewhen spiMapping.hit(address) {
    io.spiBus.sel := True
  } elsewhen psgMapping.hit(address) {
    io.psgBus.sel := True
  } elsewhen i2cMapping.hit(address) {
    io.i2cBus.sel := True
  } otherwise {
    io.busErr := cpuTransferActive // Out-of-bounds active transfer
  }

  // ----------------------
  //    Buses mapping
  // ----------------------
  // Separate standard peripherals from the smart SDRAM controller
  val buses = List(
    io.romBus, io.ramBus, io.ledBus, io.videoBus,
    io.counterBus, io.ledsBus, io.dipSwitchesBus, io.usbBus,
    io.timerBus, io.spiBus, io.cacheStatsBus, io.i2cBus,
  )

  for (bus <- buses) {
    bus.address := io.cpuBus.address
    bus.dataOut := io.cpuBus.dataOut
    bus.lds := io.cpuBus.lds
    bus.uds := io.cpuBus.uds
    bus.wr := gatedWrite
  }

  // SDRAM/PSG manage extended waits. UART16750 detects transfer-ending
  // edges, so it also needs stable write direction throughout the access:
  // pulsing WR while CS remains asserted creates unintended RD edges.
  val fullCycleBuses = List(io.sdRamBus, io.psgBus, io.uartBus, io.midiBus)
  for (bus <- fullCycleBuses) {
    bus.address := io.cpuBus.address
    bus.dataOut := io.cpuBus.dataOut
    bus.lds := io.cpuBus.lds
    bus.uds := io.cpuBus.uds
    bus.wr := io.cpuBus.wr
  }

  // Every peripheral participates; devices without extended waits drive True.
  val deviceBuses = buses ++ fullCycleBuses
  io.clockEn := standardCycleReady && deviceBuses.map(_.ready).reduce(_ && _)

  io.cpuBus.dataIn := 0
  when(io.romBus.sel) {
    io.cpuBus.dataIn := io.romBus.dataIn
  } elsewhen io.ramBus.sel {
    io.cpuBus.dataIn := io.ramBus.dataIn
  } elsewhen io.ledBus.sel {
    io.cpuBus.dataIn := io.ledBus.dataIn
  } elsewhen io.uartBus.sel {
    io.cpuBus.dataIn := io.uartBus.dataIn
  } elsewhen io.midiBus.sel {
    io.cpuBus.dataIn := io.midiBus.dataIn
  } elsewhen (io.videoBus.palSel || io.videoBus.ctrlSel || io.videoBus.fbSel) {
    io.cpuBus.dataIn := io.videoBus.dataIn
  } elsewhen io.sdRamBus.sel {
    io.cpuBus.dataIn := io.sdRamBus.dataIn
  } elsewhen io.counterBus.sel {
    io.cpuBus.dataIn := io.counterBus.dataIn
  } elsewhen io.ledsBus.sel {
    io.cpuBus.dataIn := io.ledsBus.dataIn
  } elsewhen io.dipSwitchesBus.sel {
    io.cpuBus.dataIn := io.dipSwitchesBus.dataIn
  } elsewhen io.cacheStatsBus.sel {
    io.cpuBus.dataIn := io.cacheStatsBus.dataIn
  } elsewhen io.usbBus.sel {
    io.cpuBus.dataIn := io.usbBus.dataIn
  } elsewhen io.timerBus.sel {
    io.cpuBus.dataIn := io.timerBus.dataIn
  } elsewhen io.spiBus.sel {
    io.cpuBus.dataIn := io.spiBus.dataIn
  } elsewhen io.psgBus.sel {
    io.cpuBus.dataIn := io.psgBus.dataIn
  } elsewhen io.i2cBus.sel {
    io.cpuBus.dataIn := io.i2cBus.dataIn
  }
}
