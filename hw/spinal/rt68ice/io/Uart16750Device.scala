package rt68ice.io

import rt68ice.core.M68KDeviceBus
import spinal.core._
import spinal.lib._
import spinal.lib.com.uart.Uart

//noinspection TypeAnnotation
//noinspection ScalaWeakerAccess
case class Uart16750Device() extends Component {
  val io = new Bundle {
    val bus = slave(M68KDeviceBus())
    val uart = master(Uart())
  }

  // Fixed bus wait states are handled by BusController.
  io.bus.ready := True

  val uart = new Uart16750BB()

  // Default Settings
  uart.io.BAUDCE := True
  uart.io.RCLK := !uart.io.BAUDOUTN
  // SEL is address-only; qualify the upper-byte lane so idle addresses
  // and lower-byte accesses cannot acknowledge reads or pop the RX FIFO.
  uart.io.CS := io.bus.sel && io.bus.uds
  uart.io.RD := !io.bus.wr
  uart.io.WR := io.bus.wr
  uart.io.A := io.bus.address(3 downto 1)
  uart.io.SIN := io.uart.rxd
  uart.io.CTSN := False
  uart.io.DSRN := False
  uart.io.RIN := False
  uart.io.DCDN := False
  io.uart.txd := uart.io.SOUT
  io.bus.irq := uart.io.INT

  // Data bus mapping (access by byte, i.e. move.b)
  uart.io.DIN := io.bus.dataOut(15 downto 8)
  io.bus.dataIn(15 downto 8) := uart.io.DOUT
  io.bus.dataIn(7 downto 0) := 0
}
