; Independent MIDI UART16750: even byte addresses select the upper CPU byte lane.
MIDI_BASE   equ $021C4000
MIDI_RBR    equ MIDI_BASE+$00   ; Receive buffer, DLAB=0
MIDI_THR    equ MIDI_BASE+$00   ; Transmitter holding register, DLAB=0
MIDI_DLL    equ MIDI_BASE+$00   ; Divisor low byte, DLAB=1
MIDI_IER    equ MIDI_BASE+$02   ; Interrupt enable, DLAB=0
MIDI_DLM    equ MIDI_BASE+$02   ; Divisor high byte, DLAB=1
MIDI_IIR    equ MIDI_BASE+$04
MIDI_FCR    equ MIDI_BASE+$04   ; FIFO control register (write alias)
MIDI_LCR    equ MIDI_BASE+$06
MIDI_MCR    equ MIDI_BASE+$08
MIDI_LSR    equ MIDI_BASE+$0A
MIDI_MSR    equ MIDI_BASE+$0C
