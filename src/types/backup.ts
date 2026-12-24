export type SectionKey = 'calls' | 'sms' | 'contacts';

export interface BackupRecord {
  id: string;
  section: SectionKey;
  date: string; // "yyyy-MM-dd HH:mm:ss" for sms/calls, "" for contacts
  kind: string; // واردة | صادرة | فائتة | مرفوضة | مرسلة | ""
  a: string; // sms: sender/number, calls: number, contacts: name
  b: string; // sms: body, calls: cached name, contacts: number
  c: string; // sms: contact name (optional), calls: duration e.g. "125ث"
  d?: string; // calls: full call details (duration, end time, number type, location, features)
}

export interface PermissionsState {
  sms: boolean;
  calls: boolean;
  contacts: boolean;
}

export interface PendingUpdate {
  id: string;
  epoch: number;
  section: SectionKey;
  line: string;
  ts: number;
}

export function formatStamp(d: Date): string {
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`;
}

export function cleanField(x: string): string {
  return x.replace(/\r/g, ' ').replace(/\n/g, ' ').replace(/ \| /g, ' / ').trim();
}

export function parseDurationSeconds(s: string): number {
  const n = Number(s.replace(/ث$/, '').trim());
  return Number.isNaN(n) || n < 0 ? 0 : Math.floor(n);
}

export function formatDurationArabic(sec: number): string {
  if (sec <= 0) return '0 ثانية';
  const h = Math.floor(sec / 3600);
  const m = Math.floor((sec % 3600) / 60);
  const s = sec % 60;
  const parts: string[] = [];
  if (h > 0) parts.push(`${h} س`);
  if (m > 0) parts.push(`${m} د`);
  if (s > 0 || (h === 0 && m === 0)) parts.push(`${s} ث`);
  return parts.join(' ');
}

export function buildCallDetails(
  date: string,
  kind: string,
  durRaw: string,
  extras?: {
    numberType?: string;
    features?: string[];
    location?: string;
    country?: string;
  }
): string {
  const durSec = parseDurationSeconds(durRaw);
  const parts: string[] = [`مدة المكالمة: ${formatDurationArabic(durSec)}`];

  if (durSec > 0 && date.length >= 19) {
    const parsed = new Date(date.replace(' ', 'T'));
    if (!Number.isNaN(parsed.getTime())) {
      const end = new Date(parsed.getTime() + durSec * 1000);
      const pad = (n: number) => String(n).padStart(2, '0');
      parts.push(`الانتهاء: ${pad(end.getHours())}:${pad(end.getMinutes())}:${pad(end.getSeconds())}`);
    }
  } else if (kind === 'فائتة') {
    parts.push('لم يتم الرد');
  } else if (kind === 'مرفوضة') {
    parts.push('تم رفض المكالمة');
  }

  if (extras?.numberType) parts.push(`نوع الرقم: ${extras.numberType}`);
  if (extras?.features?.length) parts.push(...extras.features);
  if (extras?.location) parts.push(`الموقع: ${extras.location}`);
  if (extras?.country) parts.push(`الدولة: ${extras.country}`);

  return cleanField(parts.join(' • '));
}

export function recordToLine(r: BackupRecord): string {
  if (r.section === 'sms') {
    return `${r.date} | ${r.kind} | ${cleanField(r.a)} | ${cleanField(r.c)} | ${cleanField(r.b)}`;
  }
  if (r.section === 'calls') {
    const details = r.d?.trim() ? cleanField(r.d) : buildCallDetails(r.date, r.kind, r.c);
    return `${r.date} | ${r.kind} | ${cleanField(r.a)} | ${cleanField(r.b)} | ${r.c} | ${details}`;
  }
  return `${cleanField(r.a)} | ${cleanField(r.b)}`;
}

export function buildTxtContent(records: BackupRecord[], section: SectionKey): string {
  const filtered = records.filter((r) => r.section === section);
  if (filtered.length === 0) return '';
  const ordered =
    section === 'contacts'
      ? [...filtered].sort((x, y) => x.a.localeCompare(y.a, 'ar'))
      : [...filtered].sort((x, y) => x.date.localeCompare(y.date));
  return ordered.map(recordToLine).join('\n') + '\n';
}

export function parseRecordsForUi(records: BackupRecord[], section: SectionKey): BackupRecord[] {
  const filtered = records.filter((r) => r.section === section);
  if (section === 'contacts') {
    return [...filtered].sort((x, y) => x.a.toLowerCase().localeCompare(y.a.toLowerCase(), 'ar'));
  }
  return [...filtered].sort((x, y) => y.date.localeCompare(x.date));
}

export function dayLabel(key: string): string {
  const now = new Date();
  const pad = (n: number) => String(n).padStart(2, '0');
  const today = `${now.getFullYear()}-${pad(now.getMonth() + 1)}-${pad(now.getDate())}`;
  const yestDate = new Date(now.getTime() - 86_400_000);
  const yest = `${yestDate.getFullYear()}-${pad(yestDate.getMonth() + 1)}-${pad(yestDate.getDate())}`;
  if (key === today) return `اليوم  •  ${key}`;
  if (key === yest) return `أمس  •  ${key}`;
  return key;
}

export function timeOf(date: string): string {
  return date.length >= 19 ? date.substring(11, 19) : '';
}

export function durText(s: string): string {
  const n = Number(s.replace(/ث$/, '').trim());
  if (Number.isNaN(n)) return s;
  if (n <= 0) return '0 ث';
  const h = Math.floor(n / 3600);
  const m = Math.floor((n % 3600) / 60);
  const sec = n % 60;
  const parts: string[] = [];
  if (h > 0) parts.push(`${h} س`);
  if (m > 0) parts.push(`${m} د`);
  if (sec > 0 || (h === 0 && m === 0)) parts.push(`${sec} ث`);
  return parts.join(' ');
}

export function kindColor(k: string): string {
  switch (k) {
    case 'واردة':
      return '#16A34A';
    case 'صادرة':
    case 'مرسلة':
      return '#2563EB';
    case 'فائتة':
      return '#DC2626';
    case 'مرفوضة':
      return '#EA580C';
    default:
      return '#6B7280';
  }
}
