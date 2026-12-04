.syntax unified
.thumb
.text
.global handler
handler:
    cmp     r1, #1
    blt     fallback
    ldrb    r3, [r0]
    cmp     r3, #0x09
    beq     rxresp
    cmp     r3, #0x0c
    bne     fallback
    cmp     r1, #2
    blt     fallback
    ldrb    r5, [r0, #1]
    adds    r4, r0, #2
    subs    r6, r1, #2
    ldr     r7, =0x40020100
    ldr     r0, =0x4002005c
    ldr     r2, [r0]
    lsrs    r2, r2, #1
    lsls    r2, r2, #1
    str     r2, [r0]
copy_loop:
    cmp     r6, #0
    beq     set_go
    ldrb    r3, [r4]
    strb    r3, [r7]
    adds    r4, r4, #1
    adds    r7, r7, #1
    subs    r6, r6, #1
    b       copy_loop
set_go:
    ldr     r2, [r0]
    ldr     r1, =0x40000000
    orrs    r2, r1
    str     r2, [r0]
    ldr     r3, =0x40020000
    lsls    r2, r5, #3
    str     r2, [r3, #8]
    ldr     r2, =0x80005
    str     r2, [r3, #0x10]
    ldr     r1, =0x00060000
settle:
    subs    r1, r1, #1
    bne     settle
    ldr     r2, [r0]
    ldr     r1, =0x40000000
    bics    r2, r1
    str     r2, [r0]
    b       rxresp
rxresp:
    ldr     r0, =0x40020200
    movs    r1, #16
    push    {r0, r1}
    movs    r0, #0x0f
    movs    r1, #0x28
    ldr     r3, =0x10e7d
    blx     r3
    movs    r0, #0
    ldr     r3, =0x11e65
    blx     r3
    pop     {r0, r1}
    ldr     r3, =0x11e75
    blx     r3
    ldr     r3, =0x11dbd
    blx     r3
    movs    r0, #0
    ldr     r3, =0x11a9d
    bx      r3
fallback:
    ldr     r3, =0x7753
    blx     r3
    ldr     r3, =0x11be5
    bx      r3
.ltorg
