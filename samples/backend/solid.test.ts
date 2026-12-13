import { describe, it, expect } from 'vitest'
import { nextRecheck, LADDER_DAYS, TYPED_TOP_DAYS } from './solid.ts'

const typed = (prevDays: number | null, passed = true, interviewInDays: number | null = null) =>
  nextRecheck({ prevDays, passed, inputMode: 'typed', interviewInDays })
const voice = (prevDays: number | null, passed = true, interviewInDays: number | null = null) =>
  nextRecheck({ prevDays, passed, inputMode: 'voice', interviewInDays })

describe('nextRecheck', () => {
  it('ladder is 3 → 7 → 21 → 60', () => expect(LADDER_DAYS).toEqual([3, 7, 21, 60]))
  it('first pass starts at 3 either way', () => {
    expect(typed(null).intervalDays).toBe(3)
    expect(voice(null).intervalDays).toBe(3)
  })
  it('voice recall climbs one rung to the top', () => {
    expect(voice(3).intervalDays).toBe(7)
    expect(voice(7).intervalDays).toBe(21)
    expect(voice(21).intervalDays).toBe(60)
  })
  it('typed recall climbs too, but only voice reaches the top rung', () => {
    expect(TYPED_TOP_DAYS).toBe(21)
    expect(typed(3).intervalDays).toBe(7)
    expect(typed(7).intervalDays).toBe(21)
    expect(typed(21).intervalDays).toBe(21)
  })
  it('typed recall never pulls a topic down from the top rung', () => expect(typed(60).intervalDays).toBe(60))
  it('the top rung stays', () => expect(voice(60).intervalDays).toBe(60))
  it('an off-ladder value snaps to the rung at or below it', () => {
    expect(voice(10).intervalDays).toBe(21)
    expect(typed(10).intervalDays).toBe(21)
  })
  it('a fail resets to 3', () => {
    expect(typed(60, false).intervalDays).toBe(3)
    expect(voice(21, false).intervalDays).toBe(3)
  })
  it('without an interview the check is due on the rung', () => expect(voice(21)).toEqual({ intervalDays: 60, dueInDays: 60 }))
  it('an interview in D days pulls the due date to max(1, round(0.15·D))', () => {
    expect(voice(21, true, 20).dueInDays).toBe(3)    // round(3.0)
    expect(typed(60, true, 2).dueInDays).toBe(1)     // max(1, round(0.3))
    expect(typed(null, true, 100).dueInDays).toBe(3) // ladder already shorter
  })
  it('the interview cap moves only the due date, so the rung survives it', () => {
    const near = voice(21, true, 20)
    expect(near).toEqual({ intervalDays: 60, dueInDays: 3 })
    // After the interview the next pass climbs from 60, not from the capped 3.
    expect(voice(near.intervalDays).intervalDays).toBe(60)
  })
  it('a past or zero-day interview is ignored', () => {
    expect(typed(21, true, 0).dueInDays).toBe(21)
    expect(typed(21, true, -3).dueInDays).toBe(21)
  })
})
