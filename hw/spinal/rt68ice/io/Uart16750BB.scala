package rt68ice.io

import spinal.core._

import scala.language.postfixOps

//noinspection TypeAnnotation
//noinspection ScalaWeakerAccess
class Uart16750BB extends BlackBox {
  // Define IO
  val io = new Bundle {
    val CLK = in Bool() // Clock
    val RST = in Bool() // Reset
    val BAUDCE = in Bool() // Baudrate generator clock enable
    val CS = in Bool() // Chip select
    val WR = in Bool() // Write to UART
    val RD = in Bool() // Read from UART
    val A = in Bits(3 bits) // Register select
    val DIN= in Bits(8 bits)// Data bus input
    val DOUT = out Bits(8 bits) // Data bus output
    val DDIS = out Bool() // Driver disable
    val INT = out Bool() // Interrupt output
    val OUT1N = out Bool() // Output 1
    val OUT2N = out Bool() // Output 2
    val RCLK = in Bool() // Receiver clock (16x baudrate)
    val BAUDOUTN = out Bool() // Baudrate generator output (16x baudrate)
    val RTSN = out Bool() // RTS output
    val DTRN = out Bool() // DTR output
    val CTSN = in Bool() // CTS input
    val DSRN = in Bool() // DSR input
    val DCDN = in Bool() // DCD input
    val RIN = in Bool() // RI input
    val SIN = in Bool() // Receiver input
    val SOUT = out Bool() // Transmitter output
  }

  // Map the clock domain
  // Mapped in the wrapper
  mapClockDomain(clock = io.CLK, reset = io.RST, resetActiveLevel = HIGH)

  setDefinitionName("uart_16750") // This tells SpinalHDL which Verilog module to instantiate
  // Merge supporting entities and the UART into mergeRTL.vhd.
  // Use the generic FIFO; exclude the Altera-specific Cyclone II alternative.
  addRTLPath("hw/vhdl/uart16750/slib_clock_div.vhd")
  addRTLPath("hw/vhdl/uart16750/slib_counter.vhd")
  addRTLPath("hw/vhdl/uart16750/slib_edge_detect.vhd")
  addRTLPath("hw/vhdl/uart16750/slib_fifo.vhd")
  addRTLPath("hw/vhdl/uart16750/slib_input_filter.vhd")
  addRTLPath("hw/vhdl/uart16750/slib_input_sync.vhd")
  addRTLPath("hw/vhdl/uart16750/slib_mv_filter.vhd")
  addRTLPath("hw/vhdl/uart16750/uart_baudgen.vhd")
  addRTLPath("hw/vhdl/uart16750/uart_interrupt.vhd")
  addRTLPath("hw/vhdl/uart16750/uart_receiver.vhd")
  addRTLPath("hw/vhdl/uart16750/uart_transmitter.vhd")
  addRTLPath("hw/vhdl/uart16750/uart_16750.vhd")
  noIoPrefix() // Remove io_ prefix
}
