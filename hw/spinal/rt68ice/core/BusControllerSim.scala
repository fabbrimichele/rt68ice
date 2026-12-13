package rt68ice.core

import spinal.core.sim._

object BusControllerSim extends App {
  SimConfig.compile(BusController()).doSim { dut =>
    dut.clockDomain.forkStimulus(period = 10)

    dut.io.cpuBus.address #= 0
    dut.io.cpuBus.dataOut #= 0
    dut.io.cpuBus.wr #= false
    dut.io.cpuBus.uds #= false
    dut.io.cpuBus.lds #= false
    dut.io.busState #= 1 // No memory access

    val devicePorts = Seq(
      dut.io.romBus,
      dut.io.ramBus,
      dut.io.ledBus,
      dut.io.uartBus,
      dut.io.midiBus,
      dut.io.videoBus,
      dut.io.sdRamBus,
      dut.io.counterBus,
      dut.io.ledsBus,
      dut.io.dipSwitchesBus,
      dut.io.cacheStatsBus,
      dut.io.usbBus,
      dut.io.timerBus,
      dut.io.spiBus, dut.io.psgBus, dut.io.i2cBus
    )
    devicePorts.foreach { port =>
      port.dataIn #= 0
      port.irq #= false
      port.ready #= true
    }

    dut.clockDomain.waitSampling(2)

    // With no CPU access, each bundled READY must still participate in the
    // final enable. Devices are responsible for reporting ready while idle.
    for (port <- devicePorts) {
      port.ready #= false
      sleep(1)
      assert(!dut.io.clockEn.toBoolean, "A device READY low did not hold the CPU")
      port.ready #= true
      sleep(1)
      assert(dut.io.clockEn.toBoolean, "CPU remained held with all devices ready")
    }

    def driveTransfer(address: Long, busState: Int, uds: Boolean, lds: Boolean): Unit = {
      dut.io.cpuBus.address #= address
      dut.io.busState #= busState
      dut.io.cpuBus.uds #= uds
      dut.io.cpuBus.lds #= lds
      sleep(1)
    }

    // A continuously driven or post-incremented address is not an access when
    // the CPU is idle or both data strobes are inactive.
    driveTransfer(0x02020000L, busState = 1, uds = false, lds = false)
    assert(!dut.io.busErr.toBoolean, "An idle unmapped address raised BERR")

    driveTransfer(0x02020000L, busState = 3, uds = false, lds = false)
    assert(!dut.io.busErr.toBoolean, "An unstrobed post-increment address raised BERR")

    // A genuine transfer to an unmapped address must still raise BERR.
    driveTransfer(0x02020000L, busState = 2, uds = true, lds = true)
    assert(dut.io.busErr.toBoolean, "An active unmapped read did not raise BERR")

    driveTransfer(0x02020000L, busState = 3, uds = false, lds = true)
    assert(dut.io.busErr.toBoolean, "An active unmapped write did not raise BERR")

    // Mapped SDRAM accesses and TG68K autovector interrupt-acknowledge cycles
    // remain valid transfers.
    driveTransfer(0x00800000L, busState = 3, uds = true, lds = true)
    assert(dut.io.sdRamBus.sel.toBoolean, "The second SDRAM bank was not selected")
    assert(!dut.io.busErr.toBoolean, "The second SDRAM bank raised BERR")

    driveTransfer(0x00c00000L, busState = 3, uds = true, lds = true)
    assert(dut.io.sdRamBus.sel.toBoolean, "The final 2 MiB SDRAM mapping was not selected")
    assert(!dut.io.busErr.toBoolean, "The final 2 MiB SDRAM mapping raised BERR")

    // This is the upper-SDRAM address reported by EmuTOS after the Line-F
    // exception. It must remain a valid, strobe-qualified SDRAM transfer.
    driveTransfer(0x00d82000L, busState = 2, uds = true, lds = true)
    assert(dut.io.sdRamBus.sel.toBoolean, "$D82000 was not selected as SDRAM")
    assert(!dut.io.busErr.toBoolean, "$D82000 raised BERR")

    driveTransfer(0x01fffffeL, busState = 3, uds = true, lds = true)
    assert(dut.io.sdRamBus.sel.toBoolean, "The final SDRAM word was not selected")
    assert(!dut.io.busErr.toBoolean, "The final SDRAM word raised BERR")

    // The independent MIDI UART must select its own bus and return its data,
    // without selecting the console UART. Register accesses use the upper byte.
    dut.io.uartBus.dataIn #= 0x5A00
    dut.io.midiBus.dataIn #= 0xA500
    driveTransfer(0x021C4000L, busState = 2, uds = true, lds = false)
    assert(dut.io.midiBus.sel.toBoolean && !dut.io.uartBus.sel.toBoolean,
      "MIDI access did not select only the MIDI UART")
    assert(!dut.io.busErr.toBoolean && dut.io.cpuBus.dataIn.toInt == 0xA500,
      "MIDI read raised BERR or returned the wrong UART data")

    driveTransfer(0x02104000L, busState = 2, uds = true, lds = false)
    assert(dut.io.uartBus.sel.toBoolean && !dut.io.midiBus.sel.toBoolean,
      "Console access also selected the MIDI UART")
    assert(dut.io.cpuBus.dataIn.toInt == 0x5A00, "Console read returned MIDI data")

    // UART direction must stay write for the full access. A gated pulse
    // turns its low phases into false reads in the UART16750 wrapper.
    for ((address, port) <- Seq(
      (0x02104000L, dut.io.uartBus), (0x021C4000L, dut.io.midiBus))) {
      dut.io.cpuBus.wr #= true
      driveTransfer(address, busState = 3, uds = true, lds = false)
      for (_ <- 0 until 4) {
        sleep(1)
        assert(port.wr.toBoolean, "UART write direction pulsed during a write access")
        dut.clockDomain.waitSampling()
      }
      dut.io.cpuBus.wr #= false
      driveTransfer(address, busState = 2, uds = true, lds = false)
      assert(!port.wr.toBoolean, "UART read retained write direction")
      driveTransfer(address, busState = 1, uds = false, lds = false)
    }

    driveTransfer(0xfffffff2L, busState = 2, uds = true, lds = true)
    assert(!dut.io.busErr.toBoolean, "An interrupt-acknowledge cycle raised BERR")

    // Interrupt priorities descend from USB 6 through MIDI 2.
    dut.io.timerBus.irq #= true
    sleep(1)
    assert(dut.io.ipl.toInt == 2, "The timer did not request interrupt level 5")

    dut.io.videoBus.irq #= true
    sleep(1)
    assert(dut.io.ipl.toInt == 2, "Video incorrectly took priority over the timer")

    dut.io.usbBus.irq #= true
    sleep(1)
    assert(dut.io.ipl.toInt == 1, "USB did not take priority over the timer")

    dut.io.usbBus.irq #= false
    dut.io.timerBus.irq #= false
    sleep(1)
    assert(dut.io.ipl.toInt == 3, "Video did not request interrupt level 4")

    dut.io.videoBus.irq #= false
    dut.io.uartBus.irq #= true
    sleep(1)
    assert(dut.io.ipl.toInt == 4, "UART did not request interrupt level 3")
    dut.io.uartBus.irq #= false
    sleep(1)
    assert(dut.io.ipl.toInt == 7, "Clearing all interrupt sources did not restore idle IPL")

    dut.io.midiBus.irq #= true
    sleep(1)
    assert(dut.io.ipl.toInt == 5, "MIDI did not request interrupt level 2")

    // Every higher-priority source must override a pending MIDI request.
    // Clearing that source must expose MIDI again, without losing its IRQ.
    for ((port, encodedIpl, name) <- Seq(
      (dut.io.uartBus, 4, "console UART"),
      (dut.io.videoBus, 3, "video"),
      (dut.io.timerBus, 2, "timer"),
      (dut.io.usbBus, 1, "USB"))) {
      port.irq #= true
      sleep(1)
      assert(dut.io.ipl.toInt == encodedIpl, s"$name did not take priority over MIDI")
      port.irq #= false
      sleep(1)
      assert(dut.io.ipl.toInt == 5, s"MIDI IRQ was lost after clearing $name")
    }

    // Level-2 autovector acknowledge is a valid CPU-space read. It does not
    // clear the peripheral's request: the UART handler must service it.
    driveTransfer(0xfffffff4L, busState = 2, uds = true, lds = true)
    assert(!dut.io.busErr.toBoolean, "MIDI interrupt acknowledge raised BERR")
    assert(dut.io.ipl.toInt == 5, "Acknowledging MIDI incorrectly cleared its IRQ")
    dut.io.midiBus.irq #= false
    sleep(1)
    assert(dut.io.ipl.toInt == 7, "Clearing MIDI did not restore idle IPL")

    println("Bus controller checks passed: READY, BERR, console/MIDI isolation, stable UART direction and IRQ priorities including MIDI level 2")
  }
}
