; Monitor-loaded MIDI OUT test for the independent T16450 at $021C4000.
; MT-32 standard melody channel 2; GM/MT-32 alternate channel 1; drums 10.
; Select the matching synth on MT32-pi manually. No reset/mode SysEx is sent.
; Build: make target/app/midi_out_test.bin
    section .text, code

MIDI_POLL_LIMIT equ 100000

start:
    move.w  sr,-(sp)
    ori.w   #$0700,sr
    clr.b   abort_phrase
    lea     msg_title,a0
    bsr     put_str
    bsr     midi_init
    bne     init_error
menu:
    clr.b   abort_phrase
    lea     msg_menu,a0
    bsr     put_str
    bsr     get_chr
    cmpi.b  #'e',d0
    beq     finish
    cmpi.b  #ESC,d0
    beq     finish
    cmpi.b  #'p',d0
    beq     panic
    cmpi.b  #'s',d0
    beq     status
    cmpi.b  #'d',d0
    beq     drums
    cmpi.b  #'1',d0
    beq     mt_tone
    cmpi.b  #'2',d0
    beq     gm_tone
    cmpi.b  #'3',d0
    beq     mt_scale
    cmpi.b  #'4',d0
    beq     gm_scale
    bra     menu
mt_tone:
    moveq   #1,d4                  ; MIDI channel 2, encoded zero-based.
    bra     tone
gm_tone:
    moveq   #0,d4                  ; MIDI channel 1 (GM or MT-32 alternate).
tone:
    lea     note_a,a2
    moveq   #0,d5                  ; DBRA count: one note.
    move.l  #1000,d7               ; One second per note.
    bra     play
mt_scale:
    moveq   #1,d4
    bra     scale
gm_scale:
    moveq   #0,d4
scale:
    lea     notes_scale,a2
    moveq   #7,d5
    move.l  #250,d7
    bra     play
drums:
    moveq   #9,d4                  ; MIDI channel 10.
    lea     notes_drums,a2
    moveq   #7,d5
    move.l  #150,d7
play:
    lea     msg_play,a0
    bsr     put_str
    bsr     midi_prepare
    bne     io_error
.loop:
    moveq   #0,d6
    move.b  (a2)+,d6
    moveq   #$90,d0
    or.b    d4,d0
    move.w  d6,d2
    moveq   #80,d3
    bsr     midi_send3
    bne     io_error
    move.l  d7,d0
    bsr     delay_ms
    ; Explicit Note Off even when ESC interrupted the delay.
    moveq   #0,d0
    move.b  #$80,d0
    or.b    d4,d0
    move.w  d6,d2
    moveq   #0,d3
    bsr     midi_send3
    bne     io_error
    tst.b   abort_phrase
    bne     .done
    moveq   #50,d0
    bsr     delay_ms
    tst.b   abort_phrase
    bne     .done
    dbra    d5,.loop
.done:
    bsr     midi_drain
    bne     io_error
    lea     msg_sent,a0
    bsr     put_str
    bra     menu
panic:
    bsr     midi_panic
    bne     io_error
    bsr     midi_drain
    bne     io_error
    lea     msg_panic,a0
    bsr     put_str
    bra     menu
status:
    lea     msg_lcr,a0
    bsr     put_str
    moveq   #0,d0
    move.b  MIDI_LCR,d0
    bsr     bin_to_hex_w
    lea     msg_lsr,a0
    bsr     put_str
    moveq   #0,d0
    move.b  MIDI_LSR,d0
    bsr     bin_to_hex_w
    lea     msg_newline,a0
    bsr     put_str
    bra     menu
finish:
    bsr     midi_panic
    bne     io_error
    bsr     midi_drain
    bne     io_error
    bra     return_monitor
init_error:
    lea     msg_init_error,a0
    bsr     put_str
    bra     return_monitor
io_error:
    lea     msg_io_error,a0
    bsr     put_str
return_monitor:
    move.w  (sp)+,sr
    trap    #14

; D1 = 0 on success, 1 on failed divisor/LCR readback; flags reflect D1.
; This is a dedicated MIDI UART. The monitor/console UART is left alone.
midi_init:
    move.b  #$03,MIDI_LCR
    clr.b   MIDI_IER
    clr.b   MIDI_MCR                ; No loopback or modem-control outputs.
    move.b  #$83,MIDI_LCR            ; DLAB=1, retaining 8N1.
    clr.b   MIDI_DLM
    move.b  #50,MIDI_DLL             ; 25 MHz / (16 * 50) = 31,250 baud.
    moveq   #1,d1
    cmpi.b  #50,MIDI_DLL
    bne     .restore
    tst.b   MIDI_DLM
    bne     .restore
    moveq   #0,d1
.restore:
    move.b  #$03,MIDI_LCR            ; DLAB=0, 8 data bits, no parity, 1 stop.
    cmpi.b  #$03,MIDI_LCR
    beq     .done
    moveq   #1,d1
.done:
    tst.w   d1
    rts

; D0.B = byte; D1 = status (0 sent/1 timeout). Preserves D0/D2 and other regs.
midi_write:
    move.l  d2,-(sp)
    move.l  #MIDI_POLL_LIMIT,d2
.wait:
    btst    #5,MIDI_LSR              ; THRE: holding register can accept a byte.
    bne     .send
    subq.l  #1,d2
    bne     .wait
    moveq   #1,d1
    bra     .done
.send:
    move.b  d0,MIDI_THR
    moveq   #0,d1
.done:
    move.l  (sp)+,d2
    tst.w   d1
    rts

; D0=status, D2=data1, D3=data2. Preserves message arguments; D1=status.
midi_send3:
    move.l  d0,-(sp)
    bsr     midi_write
    bne     .done
    move.b  d2,d0
    bsr     midi_write
    bne     .done
    move.b  d3,d0
    bsr     midi_write
.done:
    move.l  (sp)+,d0
    tst.w   d1
    rts

; Set sustain off, channel volume 90 and expression 127; program 0 for melody.
; D4 is zero-based channel. Program change is deliberately omitted for drums.
midi_prepare:
    moveq   #0,d0
    move.b  #$b0,d0
    or.b    d4,d0
    moveq   #64,d2
    moveq   #0,d3
    bsr     midi_send3
    bne     .done
    moveq   #7,d2
    moveq   #90,d3
    bsr     midi_send3
    bne     .done
    moveq   #11,d2
    moveq   #127,d3
    bsr     midi_send3
    bne     .done
    cmpi.w  #9,d4
    beq     .done
    move.b  #$c0,d0
    or.b    d4,d0
    bsr     midi_write
    bne     .done
    moveq   #0,d0
    bsr     midi_write
.done:
    tst.w   d1
    rts

; Sustain Off, All Notes Off and All Sound Off on all 16 channels.
; Not every MT-32 controller is implemented; explicit note-offs are also used.
midi_panic:
    movem.l d0/d2-d4,-(sp)
    moveq   #0,d4
.loop:
    moveq   #0,d0
    move.b  #$b0,d0
    or.b    d4,d0
    moveq   #0,d3
    moveq   #64,d2
    bsr     midi_send3
    bne     .done
    moveq   #123,d2
    bsr     midi_send3
    bne     .done
    moveq   #120,d2
    bsr     midi_send3
    bne     .done
    addq.w  #1,d4
    cmpi.w  #16,d4
    bne     .loop
.done:
    movem.l (sp)+,d0/d2-d4
    tst.w   d1
    rts

; Wait for both holding/shift registers. T16450 raises TEMT at the last data
; bit, so allow an extra 1 ms for the stop bit before returning to the monitor.
midi_drain:
    movem.l d0/d2-d3,-(sp)
    move.l  #MIDI_POLL_LIMIT,d2
.wait:
    move.b  MIDI_LSR,d0
    andi.b  #$60,d0
    cmpi.b  #$60,d0
    beq     .stop_bit
    subq.l  #1,d2
    bne     .wait
    moveq   #1,d1
    bra     .done
.stop_bit:
    move.l  COUNTER,d2
.delay:
    move.l  COUNTER,d3
    sub.l   d2,d3
    cmpi.l  #25000,d3
    bcs     .delay
    moveq   #0,d1
.done:
    movem.l (sp)+,d0/d2-d3
    tst.w   d1
    rts

; D0 = milliseconds (<= 1000 here). Uses the latched 25 MHz hardware counter.
; ESC stops the phrase; other serial input during playback is discarded.
; Preserves all registers except flags; does not use the interrupt-driven timer.
delay_ms:
    movem.l d0-d4,-(sp)
    mulu.w  #25000,d0
    move.l  d0,d4
    move.l  COUNTER,d2
.loop:
    bsr     poll_chr
    beq     .time
    cmpi.b  #ESC,d0
    bne     .time
    st      abort_phrase
    bra     .done
.time:
    move.l  COUNTER,d3
    sub.l   d2,d3
    cmp.l   d4,d3
    bcs     .loop
.done:
    movem.l (sp)+,d0-d4
    rts

    include '../../lib/asm/mem_map_midi.asm'
    include '../../lib/asm/mem_map_counter.asm'
    include '../../lib/asm/console_io_uart.asm'
    include '../../lib/asm/conv_hex.asm'

note_a:       dc.b 69
notes_scale:  dc.b 60,62,64,65,67,69,71,72
notes_drums:  dc.b 36,42,38,42,36,46,38,42
    even
msg_title:
    dc.b CR,LF,'** MIDI OUT test - MT32-pi **',CR,LF
    dc.b 'UART $021C4000, 31,250 baud / 8N1. Console unchanged.',CR,LF
    dc.b 'Select MT-32 or GM SoundFont on MT32-pi BEFORE its matching test.',CR,LF
    dc.b 'MT-32: standard channels (part 1 on channel 2).',CR,LF
    dc.b 'GM: channel 1; also usable with MT-32 alternate channel assignment.',CR,LF
    dc.b 'No synth-switch/reset SysEx is sent. ESC during playback stops the phrase.',CR,LF,NUL
msg_menu:
    dc.b CR,LF,'1. MT-32 A4 tone (channel 2)',CR,LF
    dc.b '2. GM A4 tone (channel 1)',CR,LF
    dc.b '3. MT-32 C-major scale (channel 2)',CR,LF
    dc.b '4. GM C-major scale (channel 1)',CR,LF
    dc.b 'd. Percussion pattern (channel 10)',CR,LF
    dc.b 'p. Panic: all notes/sound off, all channels',CR,LF
    dc.b 's. UART status (LCR / LSR)',CR,LF,'e. Exit to monitor',CR,LF,'> ',NUL
msg_play:
    dc.b 'Sending notes; ESC cancels...',CR,LF,NUL
msg_sent:
    dc.b 'Note sequence sent (no receiver acknowledgement is available).',CR,LF,NUL
msg_panic:
    dc.b 'Panic messages sent.',CR,LF,NUL
msg_lcr:        dc.b 'LCR=$',NUL
msg_lsr:        dc.b ' LSR=$',NUL
msg_newline:    dc.b CR,LF,NUL
msg_init_error:
    dc.b 'ERROR: MIDI UART divisor/LCR readback failed. Use the MIDI-enabled bitstream.',CR,LF,NUL
msg_io_error:
    dc.b 'ERROR: MIDI UART TX timeout. Note-offs may not have reached the receiver.',CR,LF,NUL
    even
    section .bss
abort_phrase: ds.b 1
