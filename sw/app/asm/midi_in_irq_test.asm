; Interrupt-driven MIDI IN diagnostic. Requires MIDI IRQ routed to level 2.
; Run from the monitor (VBR=0), BEFORE loading EmuTOS. No MIDI OUT echo.
; Build: make target/app/midi_in_irq_test.bin
    section .text, code

start:
    move.w  sr,-(sp)
    ori.w   #$0700,sr
    move.l  VT_INT_2,saved_vector
    clr.w   rx_head
    clr.w   rx_tail
    clr.l   irq_count
    clr.l   rx_count
    clr.l   error_count
    clr.l   drop_count
    clr.b   last_lsr
    clr.b   last_iir
    clr.b   irq_fault
    moveq   #0,d5                   ; Display column, owned by foreground.
    lea     msg_title,a0
    bsr     put_str
    bsr     midi_rx_init
    bne     init_failed
    move.l  #midi_isr,VT_INT_2
    move.b  #$05,MIDI_IER           ; RX data/timeout and line-status errors.
    move.w  #$2100,sr              ; Enable level 2 and higher, supervisor.
    lea     msg_ready,a0
    bsr     put_str
poll:
    tst.b   irq_fault
    bne     handler_failed
    bsr     poll_chr
    beq     receive
    cmpi.b  #ESC,d0
    beq     finish
    cmpi.b  #'e',d0
    beq     finish
    cmpi.b  #'s',d0
    beq     status
receive:
    bsr     pop_byte
    beq     poll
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
    ; Snapshot shared counters briefly; never print with interrupts masked.
    move.w  sr,d0
    ori.w   #$0700,sr
    move.l  irq_count,d2
    move.l  rx_count,d3
    move.l  error_count,d4
    move.l  drop_count,d6
    moveq   #0,d7
    move.b  last_iir,d7
    lsl.w   #8,d7
    move.b  last_lsr,d7
    move.w  d0,sr
    lea     msg_irqs,a0
    bsr     put_str
    move.l  d2,d0
    bsr     bin_to_hex
    lea     msg_count,a0
    bsr     put_str
    move.l  d3,d0
    bsr     bin_to_hex
    lea     msg_errors,a0
    bsr     put_str
    move.l  d4,d0
    bsr     bin_to_hex
    lea     msg_drops,a0
    bsr     put_str
    move.l  d6,d0
    bsr     bin_to_hex
    lea     msg_iir,a0
    bsr     put_str
    move.w  d7,d0
    lsr.w   #8,d0
    bsr     hex_byte
    lea     msg_lsr,a0
    bsr     put_str
    move.b  d7,d0
    bsr     hex_byte
    lea     msg_newline,a0
    bsr     put_str
    moveq   #0,d5
    bra     poll
init_failed:
    lea     msg_init_error,a0
    bsr     put_str
    bra     finish
handler_failed:
    lea     msg_irq_error,a0
    bsr     put_str
finish:
    ori.w   #$0700,sr
    clr.b   MIDI_IER               ; Remove source before restoring vector.
    move.l  saved_vector,VT_INT_2
    lea     msg_exit,a0
    bsr     put_str
    move.w  (sp)+,sr
    trap    #14

; Foreground consumer. D0.B=byte, D1=1 if available, 0 if empty; Z reflects D1.
; Short critical section protects queue ownership against producer interrupts.
pop_byte:
    movem.l d2-d3/a0,-(sp)
    move.w  sr,d2
    ori.w   #$0700,sr
    moveq   #0,d1
    move.w  rx_tail,d3
    cmp.w   rx_head,d3
    beq     .done
    lea     rx_buffer,a0
    moveq   #0,d0
    move.b  (a0,d3.w),d0
    addq.w  #1,d3
    andi.w  #$00ff,d3
    move.w  d3,rx_tail
    moveq   #1,d1
.done:
    move.w  d2,sr
    movem.l (sp)+,d2-d3/a0
    tst.w   d1
    rts

; Level-2 handler: service RDA, character timeout and line status until no IRQ.
; Producer owns head; one queue slot stays unused (255-byte capacity).
; Always read RBR even when the software queue is full, to clear hardware IRQ.
midi_isr:
    movem.l d0-d3/a0,-(sp)
    addq.l  #1,irq_count
.pending:
    move.b  MIDI_IIR,d0
    btst    #0,d0
    bne     .done
    move.b  d0,last_iir
    andi.b  #$0f,d0                ; Ignore FIFO status bits in IIR.
    cmpi.b  #$04,d0
    beq     .drain
    cmpi.b  #$0c,d0
    beq     .drain
    cmpi.b  #$06,d0
    beq     .drain
    ; Unexpected source: stop it instead of looping forever in the handler.
    st      irq_fault
    clr.b   MIDI_IER
    bra     .done
.drain:
    move.b  MIDI_LSR,d0
    move.b  d0,last_lsr
    move.b  d0,d1
    andi.b  #$1e,d1
    beq     .data
    addq.l  #1,error_count
.data:
    btst    #0,d0
    beq     .pending
    move.b  MIDI_RBR,d0
    addq.l  #1,rx_count
    move.w  rx_head,d1
    move.w  d1,d2
    addq.w  #1,d2
    andi.w  #$00ff,d2
    cmp.w   rx_tail,d2
    beq     .overflow
    lea     rx_buffer,a0
    move.b  d0,(a0,d1.w)
    move.w  d2,rx_head
    bra     .drain
.overflow:
    addq.l  #1,drop_count
    bra     .drain
.done:
    movem.l (sp)+,d0-d3/a0
    rte

; Configure dedicated MIDI UART only. D1=0 success/1 failure, flags reflect D1.
; This discards previously queued MIDI input. IER remains zero on return.
midi_rx_init:
    move.b  #$03,MIDI_LCR
    clr.b   MIDI_IER
    clr.b   MIDI_MCR
    move.b  #$83,MIDI_LCR
    clr.b   MIDI_DLM
    move.b  #50,MIDI_DLL             ; 25 MHz / (16 * 50) = 31,250 baud.
    move.b  #$67,MIDI_FCR            ; 64-byte mode must be set with DLAB=1.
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
    include '../../lib/asm/isr_vector.asm'
    include '../../lib/asm/console_io_uart.asm'
    include '../../lib/asm/conv_hex.asm'

hex_digits: dc.b '0123456789ABCDEF'
msg_title:
    dc.b CR,LF,'** MIDI IN IRQ test (level 2 / H3) **',CR,LF
    dc.b 'Requires updated MIDI level-2 FPGA routing. Console unchanged.',CR,LF,NUL
msg_ready:
    dc.b 'Ready: play keys. Serial s=status, e/ESC=exit. No MIDI OUT echo.',CR,LF,NUL
msg_irqs:   dc.b CR,LF,'IRQs=$',NUL
msg_count:  dc.b ' Bytes=$',NUL
msg_errors: dc.b ' Errors=$',NUL
msg_drops:  dc.b ' Drops=$',NUL
msg_iir:    dc.b ' IIR=$',NUL
msg_lsr:    dc.b ' LSR=$',NUL
msg_newline: dc.b CR,LF,NUL
msg_init_error:
    dc.b 'ERROR: UART divisor/LCR/FIFO readback failed; UART16750 required.',CR,LF,NUL
msg_irq_error:
    dc.b CR,LF,'ERROR: unexpected MIDI interrupt source; IRQ disabled.',CR,LF,NUL
msg_exit:
    dc.b CR,LF,'MIDI IRQ disabled; level-2 vector restored. Returning to monitor.',CR,LF,NUL
    even
    section .bss
saved_vector: ds.l 1
irq_count:    ds.l 1
rx_count:     ds.l 1
error_count:  ds.l 1
drop_count:   ds.l 1
rx_head:      ds.w 1
rx_tail:      ds.w 1
last_lsr:     ds.b 1
last_iir:     ds.b 1
irq_fault:    ds.b 1
rx_buffer:    ds.b 256
    even
