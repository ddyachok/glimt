import { describe, it, expect } from 'vitest'
import { nextIntervalDays, LADDER_DAYS } from './solid.ts'

const typed = (prevDays: number | null, passed = true, interviewInDays: number | null = null) =>
  nextIntervalDays({ prevDays, passed, inputMode: 'typed', interviewInDays })
const voice = (prevDays: number | null, passed = true, interviewInDays: number | null = null) =>
  nextIntervalDays({ prevDays, passed, inputMode: 'voice', interviewInDays })

describe('nextIntervalDays', () => {
  it('ladder is 3 → 7 → 21 → 60', () => expect(LADDER_DAYS).toEqual([3, 7, 21, 60]))
  it('first pass starts at 3 either way', () => { expect(typed(null)).toBe(3); expect(voice(null)).toBe(3) })
  it('typed recall keeps the rung', () => { expect(typed(3)).toBe(3); expect(typed(21)).toBe(21) })
  it('voice recall climbs one rung', () => { expect(voice(3)).toBe(7); expect(voice(7)).toBe(21); expect(voice(21)).toBe(60) })
  it('the top rung stays', () => expect(voice(60)).toBe(60))
  it('an off-ladder value snaps to the rung at or below it', () => { expect(voice(10)).toBe(21); expect(typed(10)).toBe(7) })
  it('a fail resets to 3', () => { expect(typed(60, false)).toBe(3); expect(voice(21, false)).toBe(3) })
  it('an interview in D days caps it at max(1, round(0.15·D))', () => {
    expect(voice(21, true, 20)).toBe(3)    // round(3.0)
    expect(typed(60, true, 2)).toBe(1)     // max(1, round(0.3))
    expect(typed(3, true, 100)).toBe(3)    // ladder already shorter
  })
  it('a past or zero-day interview is ignored', () => { expect(typed(21, true, 0)).toBe(21); expect(typed(21, true, -3)).toBe(21) })
})
