const IST = 'Asia/Kolkata';

export function ist(instant?: string | null): string {
  if (!instant) return '—';
  const d = new Date(instant);
  return d.toLocaleString('en-IN', { timeZone: IST, day: '2-digit', month: 'short', hour: '2-digit', minute: '2-digit', hour12: false }) + ' IST';
}

export function age(minutes?: number | null): string {
  if (minutes == null) return '—';
  const d = Math.floor(minutes / 1440), h = Math.floor((minutes % 1440) / 60), m = minutes % 60;
  return d > 0 ? `${d}d ${h}h` : h > 0 ? `${h}h ${m}m` : `${m}m`;
}

export function istInputValue(instant: string): string {
  // yyyy-MM-ddTHH:mm in IST for <input type="datetime-local">
  const d = new Date(new Date(instant).getTime() + 5.5 * 3600 * 1000);
  return d.toISOString().slice(0, 16);
}

export const STAGES = ['PROSPECT', 'WAITING_PARENT_FORM', 'WAITING_FIRST_LOGIN', 'QUESTIONNAIRE', 'ACTIVE'] as const;
export const STAGE_LABEL: Record<string, string> = {
  PROSPECT: 'Prospect',
  WAITING_PARENT_FORM: 'Waiting parent form',
  WAITING_FIRST_LOGIN: 'Waiting first login',
  QUESTIONNAIRE: 'Questionnaire',
  ACTIVE: 'Active',
};

/** "FORM_REMINDER" -> "Form reminder", keeping acronyms (CRO, APK, SMS) upper-case. */
export function pretty(code?: string | null): string {
  if (!code) return '';
  const s = code.replace(/_/g, ' ').toLowerCase().replace(/^\w/, (c) => c.toUpperCase());
  return s.replace(/\b(cro|apk|sms|ist|id)\b/gi, (m) => m.toUpperCase());
}
