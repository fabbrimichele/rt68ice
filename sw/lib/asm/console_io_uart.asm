; =============================================================================
; Routine:    put_str
; Purpose:    Prints a null-terminated string to the serial interface.
; Input:      a0 = Pointer to the start of the string (ASCII, 0-terminated).
; Output:     None.
; Clobbers:   d0 = Last read character (will be $00 upon termination).
;             a0 = Points to the byte immediately following the null terminator.
; =============================================================================
put_str:
    movem.l d0/a0,-(sp)
.loop:
    move.b  (a0)+,d0        ; Read character from address a0 into d0,
                            ; then auto-increment a0 to point to the next char
    beq     .str_done       ; If the character is 0 (null terminator), we are done
    bsr     put_chr         ; Print the character using your existing routine
    bra     .loop           ; Repeat for next character
.str_done:
    movem.l (sp)+,d0/a0
    rts                     ; Return to caller

; =============================================================================
; Routine:    put_chr
; Purpose:    Transmits a single byte/character over the UART.
; Input:      d0.B = The 8-bit ASCII character to transmit.
; Output:     None.
; Clobbers:   d1 = Lower byte used for checking line status (LSR).
; Note:       Blocks execution (polls) until Transmitter Holding Register
;             is completely empty (THRE, bit 5).
; =============================================================================
put_chr:
    movem.l d1,-(sp)
.wait:
    move.b  UART_LSR,d1
	btst    #5,d1   		; write buffer empty?
	beq     .wait    		; eq 0, not ready, check again
	move.b  d0,UART_RBR		; write d0 to serial
    movem.l (sp)+,d1
	rts						; return

; =============================================================================
; Routine:    get_chr
; Purpose:    Reads a single byte/character from the UART receiver buffer.
; Input:      None.
; Output:     d0.B = The received 8-bit ASCII character.
; Clobbers:   d1 = Lower byte used for checking line status (LSR).
; Note:       Blocks execution (polls) until Data Ready flag (DR, bit 0)
;             is set, indicating a byte has arrived in the FIFO.
; =============================================================================
get_chr:
    movem.l d1,-(sp)
.wait:
    move.b  UART_LSR,d1     ; Read status register
    btst    #0,d1           ; read full?
    beq     .wait           ; Wait until RX ready
    move.b  UART_RBR,d0     ; Read character to d0
    movem.l (sp)+,d1
    rts

; =============================================================================
; Routine:    poll_chr
; Purpose:    Checks once for serial input and reads a character if available.
; Input:      None.
; Output:     Z = 0: d0.B contains the received character (including NUL).
;             Z = 1: No character available; d0 is unchanged.
; Clobbers:   d0.B when a character is received; condition codes.
;             All other registers and the upper 24 bits of d0 are preserved.
; Note:       Returns immediately without waiting for input.
;             Reading consumes the character from the UART receiver buffer.
;             Caller may immediately use BNE for received or BEQ for no input.
; =============================================================================
poll_chr:
    movem.l d1,-(sp)
    move.b  UART_LSR,d1
    btst    #0,d1
    beq     .return        ; No character: Z = 1
    move.b  UART_RBR,d0    ; Read character
    tst.b   d1             ; Bit 0 is set, so Z = 0 even for a NUL character
.return:
    movem.l (sp)+,d1
    rts

; =============================================================================
; Routine:    uart_init
; Purpose:    Initializes the console UART, 8N1, with interrupts disabled.
;             Defaults to 57600 baud (divisor 27), FIFOs disabled. The monitor
;             overrides the divisor to 10 (156250 baud) and FCR to $27 (64-byte
;             RX/TX FIFOs). Polling reads consume queued bytes in order;
;             put_chr conservatively waits for TX FIFO empty before each byte.
; Input:      None.
; Output:     None.
; Clobbers:   None (safe to call at early initialization boot phases).
; Note:       Temporarily manipulates the DLAB bit (Line Control Register, bit 7)
;             to write baud generator latches sharing physical register spaces.
; =============================================================================
    ifnd UART_CONSOLE_DIVISOR
UART_CONSOLE_DIVISOR equ 27
    endif
    ifnd UART_CONSOLE_FCR
UART_CONSOLE_FCR equ 0
    endif

uart_init:
	move.b  #$80,UART_LCR	; select DLAB = 1, to access the Divisor Latches of the Baud Generator
	move.b  #$00,UART_IER	; set divisor MSB to 0
	move.b  #UART_CONSOLE_DIVISOR,UART_RBR ; DLL (current divisors fit in a byte)
    move.b  #UART_CONSOLE_FCR,UART_FCR ; Set 64-byte mode while DLAB is still 1
	move.b  #$03,UART_LCR	; set options to 8N1
	move.b  #$00,UART_IER	; disable interrupt
	rts

; ===========================
; Constants
; ===========================
CR          equ     $0D
LF          equ     $0A
NUL         equ     $00
ESC         equ     $1B
BS          equ     $08
DEL         equ     $7F
SPACE       equ     $20
BEL         equ     $07

; ===========================
; Include files
; ===========================
    include '../../lib/asm/mem_map_uart.asm'
