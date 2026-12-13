/* When a proved topic comes due again (spec §6.2). Pure. */
export const LADDER_DAYS: readonly number[] = [3, 7, 21, 60]

/** Index of the rung at or below `days`; -1 below the first rung. */
function rungOf(days: number): number {
  let i = -1
  for (let k = 0; k < LADDER_DAYS.length; k++) if (LADDER_DAYS[k] <= days) i = k
  return i
}

/** A fail resets to 3. A pass on typed recall keeps the rung; on voice
 *  (the stronger evidence) it climbs one. A first pass starts at 3. An
 *  interview D days out caps the interval at max(1, round(0.15·D)). */
export function nextIntervalDays(a: {
  prevDays: number | null; passed: boolean; inputMode: 'typed' | 'voice'; interviewInDays: number | null
}): number {
  let days: number
  if (!a.passed || a.prevDays == null) days = LADDER_DAYS[0]
  else {
    const rung = Math.max(0, rungOf(a.prevDays))
    const next = a.inputMode === 'voice' ? Math.min(rung + 1, LADDER_DAYS.length - 1) : rung
    days = LADDER_DAYS[next]
  }
  if (a.interviewInDays != null && a.interviewInDays > 0) {
    days = Math.min(days, Math.max(1, Math.round(0.15 * a.interviewInDays)))
  }
  return days
}
