/* When a proved topic comes due again (spec §6.2). Pure. */
export const LADDER_DAYS: readonly number[] = [3, 7, 21, 60]

/** The highest rung typed recall can reach; the top rung needs a spoken answer. */
export const TYPED_TOP_DAYS = 21

/** Index of the rung at or below `days`; -1 below the first rung. */
function rungOf(days: number): number {
  let i = -1
  for (let k = 0; k < LADDER_DAYS.length; k++) if (LADDER_DAYS[k] <= days) i = k
  return i
}

/**
 * The next re-check of a topic.
 *
 * `intervalDays` is the topic's rung, stored as `topics.solid_interval_days`
 * and read back as `prevDays` next time. `dueInDays` is when the check is due.
 * They differ only before an interview: the date is pulled closer, the rung is
 * kept, so a topic proved at 60 days goes back to 60 after the interview.
 *
 * A fail resets to 3, and a first pass starts at 3. A pass climbs one rung;
 * typed recall stops at [TYPED_TOP_DAYS] (never pulling a topic down from
 * above it), voice (the stronger evidence) reaches the top. An interview
 * D days out caps the due date at max(1, round(0.15·D)).
 */
export function nextRecheck(a: {
  prevDays: number | null; passed: boolean; inputMode: 'typed' | 'voice'; interviewInDays: number | null
}): { intervalDays: number; dueInDays: number } {
  let intervalDays: number
  if (!a.passed || a.prevDays == null) intervalDays = LADDER_DAYS[0]
  else {
    const rung = Math.max(0, rungOf(a.prevDays))
    const top = a.inputMode === 'voice' ? LADDER_DAYS.length - 1 : rungOf(TYPED_TOP_DAYS)
    const next = rung >= top ? rung : rung + 1
    intervalDays = LADDER_DAYS[next]
  }
  let dueInDays = intervalDays
  if (a.interviewInDays != null && a.interviewInDays > 0) {
    dueInDays = Math.min(intervalDays, Math.max(1, Math.round(0.15 * a.interviewInDays)))
  }
  return { intervalDays, dueInDays }
}
