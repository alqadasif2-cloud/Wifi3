import React, { useMemo, useState } from 'react';
import {
  Download,
  Mail,
  Phone,
  Search,
  User,
  Wifi,
  WifiOff,
} from 'lucide-react';
import {
  BackupRecord,
  SectionKey,
  buildCallDetails,
  buildTxtContent,
  dayLabel,
  durText,
  kindColor,
  parseRecordsForUi,
  timeOf,
} from '../types/backup';

interface ViewerPhoneProps {
  username: string;
  records: BackupRecord[];
  engineReady: boolean;
  engineStatus: string;
  isOnline: boolean;
  onNotify: (msg: string) => void;
}

const TABS: Array<{ key: SectionKey; title: string; icon: React.ReactNode }> = [
  { key: 'calls', title: 'السجلات', icon: <Phone className="h-4 w-4" /> },
  { key: 'sms', title: 'الرسائل', icon: <Mail className="h-4 w-4" /> },
  { key: 'contacts', title: 'جهات الاتصال', icon: <User className="h-4 w-4" /> },
];

export const ViewerPhone: React.FC<ViewerPhoneProps> = ({
  username,
  records,
  engineReady,
  engineStatus,
  isOnline,
  onNotify,
}) => {
  const [tab, setTab] = useState<SectionKey>('calls');
  const [queryByTab, setQueryByTab] = useState<Record<SectionKey, string>>({
    calls: '',
    sms: '',
    contacts: '',
  });
  const [expandedCalls, setExpandedCalls] = useState<Record<string, boolean>>({});

  const activeTabDef = TABS.find((t) => t.key === tab) || TABS[0];
  const query = queryByTab[tab];

  const contactNameMap = useMemo(() => {
    const map = new Map<string, string>();
    for (const r of records) {
      if (r.section !== 'contacts') continue;
      const name = r.a.trim();
      const num = r.b.trim();
      if (!name || !num) continue;
      const lower = num.toLowerCase();
      if (!map.has(lower)) map.set(lower, name);
      const digits = num.replace(/\D/g, '');
      if (digits) {
        if (!map.has(digits)) map.set(digits, name);
        if (digits.length >= 9) {
          const tail9 = digits.slice(-9);
          if (!map.has(tail9)) map.set(tail9, name);
        }
        if (digits.length >= 8) {
          const tail8 = digits.slice(-8);
          if (!map.has(tail8)) map.set(tail8, name);
        }
      }
    }
    return map;
  }, [records]);

  const resolveSmsContactName = (r: BackupRecord): string => {
    const direct = r.c.trim();
    if (direct) return direct;
    const addr = r.a.trim();
    if (!addr) return '';
    const exact = contactNameMap.get(addr.toLowerCase());
    if (exact) return exact;
    const digits = addr.replace(/\D/g, '');
    if (!digits) return '';
    return (
      contactNameMap.get(digits) ||
      (digits.length >= 9 ? contactNameMap.get(digits.slice(-9)) : '') ||
      (digits.length >= 8 ? contactNameMap.get(digits.slice(-8)) : '') ||
      ''
    );
  };

  const filteredRecords = useMemo(() => {
    const ordered = parseRecordsForUi(records, tab);
    const q = query.trim().toLowerCase();
    if (!q) return ordered;
    return ordered.filter((r) => {
      const extraName = tab === 'sms' ? resolveSmsContactName(r) : '';
      const searchStr = `${r.kind} ${r.a} ${r.b} ${r.c} ${extraName} ${r.d || ''} ${r.date}`.toLowerCase();
      return searchStr.includes(q);
    });
  }, [records, tab, query, contactNameMap]);

  const groupedRows = useMemo(() => {
    const out: Array<{ type: 'head'; key: string; label: string } | { type: 'entry'; record: BackupRecord }> = [];
    let last = '';
    for (const r of filteredRecords) {
      const key = tab === 'contacts' ? (r.a.slice(0, 1).toUpperCase() || '#') : r.date.slice(0, 10);
      if (key !== last) {
        out.push({
          type: 'head',
          key: `h-${key}-${out.length}`,
          label: tab === 'contacts' ? key : dayLabel(key),
        });
        last = key;
      }
      out.push({ type: 'entry', record: r });
    }
    return out;
  }, [filteredRecords, tab]);

  const handleSaveTxt = () => {
    const txt = buildTxtContent(records, tab);
    if (!txt) {
      onNotify('لا توجد بيانات لحفظها');
      return;
    }
    const blob = new Blob([txt], { type: 'text/plain;charset=utf-8' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = `${tab}.txt`;
    document.body.appendChild(a);
    a.click();
    a.remove();
    URL.revokeObjectURL(url);
    onNotify(`تم حفظ الملف ${tab}.txt`);
  };

  const callSymbol = (kind: string) => {
    switch (kind) {
      case 'واردة':
        return '↙';
      case 'صادرة':
        return '↗';
      case 'فائتة':
        return '✕';
      case 'مرفوضة':
        return '⊘';
      default:
        return '•';
    }
  };

  return (
    <div className="flex flex-col items-center">
      <div className="mb-3 flex w-full max-w-[348px] items-center justify-between px-1">
        <div>
          <h3 className="font-display text-base font-bold text-slate-900">التطبيق 2 (العارض)</h3>
          <p className="font-mono text-xs text-slate-500" dir="ltr">
            com.backup.viewer
          </p>
        </div>
        <span className="text-xs text-slate-500">جهاز العرض</span>
      </div>

      {/* Android Device Frame */}
      <div className="w-full max-w-[348px] rounded-[34px] border-[6px] border-slate-900 bg-slate-900 p-1.5 shadow-xl">
        <div className="relative flex h-[640px] flex-col overflow-hidden rounded-[26px] bg-[#F3F5F9]">
          {/* Android Status Bar */}
          <div className="flex h-7 shrink-0 items-center justify-between bg-[#1D4ED8] px-4 text-[11px] text-white/95">
            <span className="tabular-nums font-medium" dir="ltr">
              19:07
            </span>
            <div className="h-2.5 w-16 rounded-full bg-blue-900/50" />
            <div className="flex items-center gap-1.5" dir="ltr">
              {isOnline ? <Wifi className="h-3.5 w-3.5 text-white" /> : <WifiOff className="h-3.5 w-3.5 text-amber-200" />}
              <span className="tabular-nums text-[10px]">94%</span>
            </div>
          </div>

          {/* Material 3 Header (#2563EB) */}
          <div className="flex shrink-0 items-center justify-between bg-[#2563EB] px-4 py-2.5 text-white shadow-sm">
            <div className="min-w-0">
              <h4 className="font-display text-lg font-bold leading-tight">
                النسخ الاحتياطية • <span dir="ltr">{username}</span>
              </h4>
              <p className="truncate text-[11px] text-white/80 tabular-nums">{engineStatus}</p>
            </div>
          </div>

          {/* Search Bar + Count / Save TXT */}
          <div className="shrink-0 px-3 pt-2.5">
            <div className="relative">
              <Search className="pointer-events-none absolute right-3 top-1/2 h-4 w-4 -translate-y-1/2 text-slate-400" />
              <input
                type="text"
                value={query}
                onChange={(e) => setQueryByTab((prev) => ({ ...prev, [tab]: e.target.value }))}
                placeholder={`بحث في ${activeTabDef.title}`}
                className="w-full rounded-[14px] border border-slate-300 bg-white py-2 pr-9 pl-3 text-xs text-slate-900 outline-none focus:border-[#2563EB]"
              />
            </div>
            <div className="mt-1.5 flex items-center justify-between px-1">
              <span className="text-xs text-slate-500 tabular-nums">{filteredRecords.length} عنصر</span>
              <button
                type="button"
                disabled={!engineReady}
                onClick={handleSaveTxt}
                className="flex items-center gap-1 rounded-lg px-2 py-1 text-xs font-semibold text-[#2563EB] transition hover:bg-blue-50 disabled:opacity-40"
              >
                <Download className="h-3.5 w-3.5" />
                حفظ كملف TXT
              </button>
            </div>
          </div>

          {/* LazyColumn Feed */}
          <div className="phone-scroll flex-1 overflow-y-auto px-3 py-2">
            {!engineReady ? (
              <div className="flex h-full items-center justify-center px-6 text-center">
                <p className="text-xs leading-relaxed text-slate-500">
                  بانتظار النسخة الأولى من هاتفك...
                  <br />
                  اضغط "رفع النسخة الأولية الآن" في التطبيق الأول لبدء المزامنة عبر Firestore.
                </p>
              </div>
            ) : groupedRows.length === 0 ? (
              <div className="flex h-full items-center justify-center px-6 text-center">
                <p className="text-xs text-slate-500">لا توجد بيانات</p>
              </div>
            ) : (
              <div className="space-y-2 pb-2">
                {groupedRows.map((row) => {
                  if (row.type === 'head') {
                    return (
                      <div key={row.key} className="pt-1.5 pr-1 text-[12px] font-bold text-[#475569]">
                        {row.label}
                      </div>
                    );
                  }

                  const r = row.record;
                  if (tab === 'sms') {
                    const col = kindColor(r.kind);
                    const number = r.a.trim();
                    const contactName = resolveSmsContactName(r);
                    const title = contactName || number || 'رقم غير معروف';
                    const showNumberSub = Boolean(contactName && number && number !== contactName);
                    return (
                      <div key={r.id} className="rounded-2xl bg-white p-3.5 shadow-[0_1px_2px_rgba(15,23,42,0.06)]">
                        <div className="flex items-start justify-between gap-2">
                          <div className="min-w-0 flex-1">
                            <p className="truncate text-sm font-bold text-slate-900" dir="auto">
                              {title}
                            </p>
                            {showNumberSub && (
                              <p className="truncate font-mono text-[11px] text-slate-500" dir="ltr">
                                {number}
                              </p>
                            )}
                          </div>
                          <span className="shrink-0 font-mono text-[11px] text-slate-500 tabular-nums" dir="ltr">
                            {timeOf(r.date)}
                          </span>
                        </div>
                        <div className="mt-1.5">
                          <span
                            className="inline-block rounded-full px-2.5 py-0.5 text-[11px] font-medium"
                            style={{ backgroundColor: `${col}1F`, color: col }}
                          >
                            {r.kind}
                          </span>
                        </div>
                        <p className="mt-2 text-[13px] leading-relaxed text-slate-700">{r.b}</p>
                      </div>
                    );
                  }

                  if (tab === 'calls') {
                    const col = kindColor(r.kind);
                    const isExpanded = Boolean(expandedCalls[r.id]);
                    const detailsText = r.d?.trim() || buildCallDetails(r.date, r.kind, r.c);
                    return (
                      <div
                        key={r.id}
                        onClick={() =>
                          setExpandedCalls((prev) => ({ ...prev, [r.id]: !prev[r.id] }))
                        }
                        className="cursor-pointer rounded-2xl bg-white p-3.5 shadow-[0_1px_2px_rgba(15,23,42,0.06)] transition hover:bg-slate-50/70"
                      >
                        <div className="flex items-center gap-3">
                          <div
                            className="flex h-10 w-10 shrink-0 items-center justify-center rounded-full text-base font-bold"
                            style={{ backgroundColor: `${col}24`, color: col }}
                          >
                            {callSymbol(r.kind)}
                          </div>
                          <div className="min-w-0 flex-1">
                            <p className="truncate text-sm font-bold text-slate-900" dir="auto">
                              {r.b.trim() ? r.b : r.a}
                            </p>
                            {r.b.trim() && (
                              <p className="truncate font-mono text-[11px] text-slate-500" dir="ltr">
                                {r.a}
                              </p>
                            )}
                            <div className="mt-1 flex flex-wrap items-center gap-1.5">
                              <span
                                className="inline-block rounded-full px-2.5 py-0.5 text-[11px] font-medium"
                                style={{ backgroundColor: `${col}1F`, color: col }}
                              >
                                {r.kind}
                              </span>
                              <span className="inline-block rounded-full bg-slate-100 px-2 py-0.5 text-[11px] font-medium text-slate-700 tabular-nums">
                                المدة: {durText(r.c)}
                              </span>
                            </div>
                          </div>
                          <div className="shrink-0 text-left">
                            <p className="font-mono text-[11px] text-slate-500 tabular-nums" dir="ltr">
                              {timeOf(r.date)}
                            </p>
                            <p className="mt-1 text-[10px] font-semibold text-[#2563EB]">
                              {isExpanded ? 'إخفاء ▲' : 'التفاصيل ▼'}
                            </p>
                          </div>
                        </div>

                        <p className="mt-2.5 border-t border-slate-100 pt-2 text-[11px] leading-relaxed text-slate-600">
                          {detailsText}
                        </p>

                        {isExpanded && (
                          <div className="mt-2 space-y-1 rounded-xl bg-slate-50 p-2.5 text-[11px] text-slate-700">
                            <div className="flex justify-between gap-2">
                              <span className="text-slate-500">التاريخ والوقت:</span>
                              <span className="font-mono tabular-nums" dir="ltr">{r.date}</span>
                            </div>
                            <div className="flex justify-between gap-2">
                              <span className="text-slate-500">نوع المكالمة:</span>
                              <span className="font-medium">{r.kind}</span>
                            </div>
                            <div className="flex justify-between gap-2">
                              <span className="text-slate-500">مدة المكالمة:</span>
                              <span className="font-medium tabular-nums">{durText(r.c)} ({r.c})</span>
                            </div>
                            <div className="flex justify-between gap-2">
                              <span className="text-slate-500">الرقم:</span>
                              <span className="font-mono" dir="ltr">{r.a}</span>
                            </div>
                            <div className="pt-1 text-slate-600">
                              <span className="font-medium text-slate-500">تفاصيل إضافية: </span>
                              {detailsText}
                            </div>
                          </div>
                        )}
                      </div>
                    );
                  }

                  // ContactCard
                  return (
                    <div key={r.id} className="rounded-2xl bg-white p-3.5 shadow-[0_1px_2px_rgba(15,23,42,0.06)]">
                      <div className="flex items-center gap-3">
                        <div className="flex h-10 w-10 shrink-0 items-center justify-center rounded-full bg-[#7C3AED]/15 text-base font-bold text-[#7C3AED]">
                          {r.a.slice(0, 1).toUpperCase() || '#'}
                        </div>
                        <div className="min-w-0 flex-1">
                          <p className="truncate text-sm font-bold text-slate-900">{r.a}</p>
                          <p className="truncate font-mono text-xs text-slate-500" dir="ltr">
                            {r.b}
                          </p>
                        </div>
                      </div>
                    </div>
                  );
                })}
              </div>
            )}
          </div>

          {/* Material 3 Bottom NavigationBar */}
          <div className="grid h-16 shrink-0 grid-cols-3 border-t border-slate-200 bg-white px-2">
            {TABS.map((t) => {
              const selected = tab === t.key;
              return (
                <button
                  key={t.key}
                  type="button"
                  onClick={() => setTab(t.key)}
                  className="flex flex-col items-center justify-center gap-1"
                >
                  <span
                    className={`flex h-7 w-14 items-center justify-center rounded-full transition-colors ${
                      selected ? 'bg-[#DBE7FF] text-[#1E3A8A]' : 'text-slate-500'
                    }`}
                  >
                    {t.icon}
                  </span>
                  <span className={`text-[11px] ${selected ? 'font-bold text-slate-900' : 'text-slate-600'}`}>
                    {t.title}
                  </span>
                </button>
              );
            })}
          </div>

          {/* Android Navigation Pill */}
          <div className="flex h-5 shrink-0 items-center justify-center bg-white">
            <div className="h-1 w-24 rounded-full bg-slate-300" />
          </div>
        </div>
      </div>
    </div>
  );
};
