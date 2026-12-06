/* Bare-metal 68000 program for M68KUpperAddressSim. No OS or cache required. */
        .equ LOW_DATA,  0x00010000
        .equ HIGH_DATA, 0x01010000
        .equ HIGHER_DATA, 0x02010000
        .equ TOP_DATA,  0x01fffff0
        .equ RESULT,    0x0000f100
        .text
        .long 0x00008000       /* Reset stack pointer. */
        .long 0x00000100       /* Reset PC. */
        .ifdef CPU_68020
        .org 0x10
        .long illegal_handler
        .org 0x74
        .long irq_handler
        .org 0x80
        .long trap_handler
        .endif
        .org 0x100
        .globl _start
_start:
        /* Existing 68000 applications use word multiply in either mode. */
        moveq #-1,d0
        moveq #2,d1
        mulu.w d1,d0
        cmpi.l #131070,d0
        bne fail
        moveq #-7,d0
        muls.w d1,d0
        cmpi.l #-14,d0
        bne fail
        .ifdef CPU_68020
        /* Extended instructions, addressing, CACR/VBR and exception frames. */
        moveq #0,d0
        move.w ccr,d0
        move.l #0x101,d0
        movec d0,cacr
        movec cacr,d1
        cmpi.l #1,d1           /* EmuTOS CPU probe: no 68030 data-cache bit. */
        bne fail
        move.l #0x12340000,d0
        movec d0,vbr
        movec vbr,d1
        cmp.l d0,d1
        bne fail
        moveq #0,d0
        movec d0,vbr
        movec d0,cacr
        move.l #0x80,d0
        extb.l d0
        cmpi.l #0xffffff80,d0
        bne fail
        move.l #100000,d0
        moveq #3,d1
        mulu.l d1,d0
        cmpi.l #300000,d0
        bne fail
        divu.l d1,d0
        cmpi.l #100000,d0
        bne fail
        moveq #-1,d0
        moveq #2,d1
        mulu.l d1,d2:d0
        cmpi.l #0xfffffffe,d0
        bne fail
        cmpi.l #1,d2
        bne fail
        moveq #-7,d0
        muls.l d1,d0
        cmpi.l #-14,d0
        bne fail
        move.l #0x12345678,d0
        bfextu d0{8:8},d1
        cmpi.l #0x34,d1
        bne fail
        lea LOW_DATA,a0
        moveq #1,d1
        move.l #0x89abcdef,4(a0,d1.l*4)
        cmpi.l #0x89abcdef,LOW_DATA+8
        bne fail
        /* Odd-address word/longword accesses are legal in 68020 mode. */
        move.l #0x11223344,LOW_DATA+1
        cmpi.l #0x11223344,LOW_DATA+1
        bne fail
        cmpi.w #0x1122,LOW_DATA+1
        bne fail
        moveq #0,d7
        trap #0
        cmpi.l #1,d7
        bne fail
        moveq #0,d6
        illegal
        cmpi.l #1,d6
        bne fail
        moveq #0,d5
        move.w #0x2000,sr
        move.w #1,0x0000f102   /* Assert testbench level-5 interrupt. */
wait_irq:
        tst.l d5
        beq wait_irq
        move.w #0x2700,sr
        cmpi.l #1,d5
        bne fail
        .endif
        move.w #0x1111,LOW_DATA
        move.w #0x2222,HIGH_DATA
        cmpi.w #0x1111,LOW_DATA
        bne fail
        cmpi.w #0x2222,HIGH_DATA
        bne fail
        /* Isolate bit 25: this address differs from LOW_DATA only in that bit. */
        move.w #0x4444,HIGHER_DATA
        cmpi.w #0x1111,LOW_DATA
        bne fail
        cmpi.w #0x4444,HIGHER_DATA
        bne fail
        move.w #0x3333,TOP_DATA
        cmpi.w #0x3333,TOP_DATA
        bne fail

        /* Exercise each byte strobe without changing the other byte. */
        move.b #0xa5,LOW_DATA
        move.b #0xc7,LOW_DATA+1
        move.b #0xb6,HIGH_DATA
        move.b #0xd8,HIGH_DATA+1
        move.b #0xc9,HIGHER_DATA
        move.b #0xea,HIGHER_DATA+1
        cmpi.w #0xa5c7,LOW_DATA
        bne fail
        cmpi.w #0xb6d8,HIGH_DATA
        bne fail

        cmpi.w #0xc9ea,HIGHER_DATA
        bne fail

        /* Longwords use two 16-bit bus transfers in 68000 mode. */
        move.l #0x11223344,LOW_DATA+4
        move.l #0x55667788,HIGH_DATA+4
        move.l #0x99aabbcc,TOP_DATA+4
        move.l #0xa1b2c3d4,HIGHER_DATA+4
        cmpi.l #0x11223344,LOW_DATA+4
        bne fail
        cmpi.l #0x55667788,HIGH_DATA+4
        bne fail
        cmpi.l #0x99aabbcc,TOP_DATA+4
        bne fail

        cmpi.l #0xa1b2c3d4,HIGHER_DATA+4
        bne fail

        /* Carry into bit 24 between the two halves of one longword. */
        movea.l #0x00fffffe,a0
        move.l #0xabcd0123,(a0)
        cmpi.l #0xabcd0123,(a0)
        bne fail
        move.w #0x5a3c,0x01fffffe
        cmpi.w #0x5a3c,0x01fffffe
        bne fail

        /* Carry into bit 25 between the halves, crossing the 32 MiB boundary. */
        movea.l #0x01fffffe,a0
        move.l #0x9876fedc,(a0)
        cmpi.l #0x9876fedc,(a0)
        bne fail

        /* Fetch instructions with each upper bit set before reporting success. */
        jmp high_entry+0x01000000
high_entry:
        jmp higher_entry+0x02000000
higher_entry:
        move.w #0x600d,RESULT
        stop #0x2700
fail:
        move.w #0xdead,RESULT
        bra fail

        .ifdef CPU_68020
irq_handler:
        cmpi.w #0x0074,6(sp)
        bne fail
        move.w #1,0x0000f104   /* Acknowledge testbench interrupt. */
        addq.l #1,d5
        rte
trap_handler:
        cmpi.w #0x0080,6(sp)
        bne fail
        addq.l #1,d7
        rte
illegal_handler:
        cmpi.w #0x0010,6(sp)
        bne fail
        addq.l #2,2(sp)        /* Skip the deliberate two-byte ILLEGAL. */
        addq.l #1,d6
        rte
        .endif
