; Monitor MIDI IN diagnostic. UART16750 at $021C4000, RX on FPGA H3.
; Raw hex dump with 64-byte RX FIFO; no UART/CPU interrupt integration needed.
; Build: make target/app/midi_in_test.bin
    section .text, code

start:
    move.w  sr,-(sp)
    ori.w   #$0700,sr
    moveq   #0,d4                   ; Received byte count.
    moveq   #0,d5                   ; Bytes on current display line.
    moveq   #0,d6                   ; Last sampled MIDI LSR.
    moveq   #0,d7                   ; LSR error observations, not lost-byte count.
    lea     msg_title,a0
    bsr     put_str
    bsr     midi_rx_init
    bne     init_failed
    lea     msg_ready,a0
    bsr     put_str
poll:
    bsr     poll_chr                ; Console input, independent of MIDI input.
    beq     receive
    cmpi.b  #ESC,d0
    beq     finish
    cmpi.b  #'e',d0
    beq     finish
    cmpi.b  #'s',d0
    beq     status
receive:
    moveq   #0,d6
    move.b  MIDI_LSR,d6             ; Read once: LSR error bits have side effects.
    move.w  d6,d1
    andi.w  #$001e,d1              ; Overrun, parity, framing, break.
    beq     .data
    addq.l  #1,d7
    lea     msg_error,a0
    bsr     put_str
    move.b  d6,d0
    bsr     hex_byte
    lea     msg_newline,a0
    bsr     put_str
    moveq   #0,d5
.data:
    btst    #0,d6
    beq     poll
    moveq   #0,d0
    move.b  MIDI_RBR,d0
    addq.l  #1,d4
    bsr     hex_byte
    moveq   #' ',d0
    bsr     put_chr
    addq.w  #1,d5
    cmpi.w  #16,d5
    bne     poll
    lea     msg_newline,a0
    bsr     put_str
    moveq   #0,d5
    bra     poll
status:
    lea     msg_count,a0
    bsr     put_str
    move.l  d4,d0
    bsr     bin_to_hex
    lea     msg_errors,a0
    bsr     put_str
    move.l  d7,d0
    bsr     bin_to_hex
    lea     msg_lsr,a0
    bsr     put_str
    move.b  d6,d0
    bsr     hex_byte
    lea     msg_newline,a0
    bsr     put_str
    moveq   #0,d5
    bra     receive
finish:
    lea     msg_exit,a0
    bsr     put_str
    move.w  (sp)+,sr
    trap    #14
init_failed:
    lea     msg_init_error,a0
    bsr     put_str
    bra     finish

; Configure dedicated MIDI UART only. D1=0 success/1 failure, flags reflect D1.
; This discards previously queued MIDI input. IER remains zero on return.
midi_rx_init:
    move.b  #$03,MIDI_LCR
    clr.b   MIDI_IER
    clr.b   MIDI_MCR
    move.b  #$83,MIDI_LCR
    clr.b   MIDI_DLM
    move.b  #50,MIDI_DLL             ; 25 MHz / (16 * 50) = 31,250 baud.
    move.b  #$27,MIDI_FCR            ; 64-byte mode must be set with DLAB=1.
    moveq   #1,d1
    cmpi.b  #50,MIDI_DLL
    bne     .restore
    tst.b   MIDI_DLM
    bne     .restore
    moveq   #0,d1
.restore:
    move.b  #$03,MIDI_LCR
    cmpi.b  #$03,MIDI_LCR
    bne     .failed
    move.b  MIDI_IIR,d0
    andi.b  #$e0,d0                  ; FIFO enabled and 64-byte mode active.
    cmpi.b  #$e0,d0
    beq     .done
.failed:
    moveq   #1,d1
.done:
    tst.w   d1
    rts

; Print D0.B as two hex digits, preserving registers.
hex_byte:
    movem.l d0-d2/a0,-(sp)
    lea     hex_digits,a0
    moveq   #0,d2
    move.b  d0,d2
    lsr.w   #4,d2
    move.b  (a0,d2.w),d0
    bsr     put_chr
    move.l  (sp),d2
    andi.w  #$000f,d2
    move.b  (a0,d2.w),d0
    bsr     put_chr
    movem.l (sp)+,d0-d2/a0
    rts

    include '../../lib/asm/mem_map_midi.asm'
    include '../../lib/asm/console_io_uart.asm'
    include '../../lib/asm/conv_hex.asm'

hex_digits: dc.b '0123456789ABCDEF'
msg_title:
    dc.b CR,LF,'** MIDI IN test (UART16750 / H3) **',CR,LF
    dc.b '31,250 baud, 8N1; raw bytes, 16 per line. Console unchanged.',CR,LF,NUL
msg_ready:
    dc.b 'Ready: play keys. Serial s=status, e/ESC=exit. No MIDI OUT echo.',CR,LF,NUL
msg_error:
    dc.b CR,LF,'RX ERROR LSR=$',NUL
msg_count:
    dc.b CR,LF,'Bytes=$',NUL
msg_errors:
    dc.b ' Error observations=$',NUL
msg_lsr:
    dc.b ' Last LSR=$',NUL
msg_newline:
    dc.b CR,LF,NUL
msg_init_error:
    dc.b 'ERROR: UART divisor/LCR/FIFO readback failed; UART16750 required.',CR,LF,NUL
msg_exit:
    dc.b CR,LF,'Returning to monitor.',CR,LF,NUL
    even
