import React, { useState } from 'react';
import { Check, Copy, Database, Download, FileText, FolderGit2, Trash2 } from 'lucide-react';
import { FIREBASE_PROJECT_INFO } from '../firebase';
import { BackupRecord, PendingUpdate, SectionKey, buildTxtContent } from '../types/backup';

interface InspectorPanelProps {
  records: BackupRecord[];
  pendingUpdates: PendingUpdate[];
  uid: string | null;
  username?: string;
  epoch: number;
  engineReady: boolean;
  updatesCount: number;
  resetBusy: boolean;
  onResetCloud: () => void;
  onNotify: (msg: string) => void;
}

export const InspectorPanel: React.FC<InspectorPanelProps> = ({
  records,
  pendingUpdates,
  uid,
  username,
  epoch,
  engineReady,
  updatesCount,
  resetBusy,
  onResetCloud,
  onNotify,
}) => {
  const [selectedFile, setSelectedFile] = useState<SectionKey>('calls');
  const [copied, setCopied] = useState(false);

  const fileNames: Record<SectionKey, string> = {
    calls: 'calls.txt',
    sms: 'sms.txt',
    contacts: 'contacts.txt',
  };

  const txtContent = engineReady ? buildTxtContent(records, selectedFile) : '';
  const lineCount = txtContent ? txtContent.trim().split('\n').length : 0;

  const handleCopy = async () => {
    if (!txtContent) return;
    try {
      await navigator.clipboard.writeText(txtContent);
      setCopied(true);
      onNotify(`تم نسخ محتوى ${fileNames[selectedFile]}`);
      setTimeout(() => setCopied(false), 1500);
    } catch {
      onNotify('تعذر النسخ إلى الحافظة');
    }
  };

  const handleDownload = () => {
    if (!txtContent) return;
    const blob = new Blob([txtContent], { type: 'text/plain;charset=utf-8' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = fileNames[selectedFile];
    document.body.appendChild(a);
    a.click();
    a.remove();
    URL.revokeObjectURL(url);
    onNotify(`تم تنزيل ${fileNames[selectedFile]}`);
  };

  const callsCount = records.filter((r) => r.section === 'calls').length;
  const smsCount = records.filter((r) => r.section === 'sms').length;
  const contactsCount = records.filter((r) => r.section === 'contacts').length;

  const uidDisplay = uid || `${username || 'eslam'} (محلي)`;

  return (
    <div className="space-y-12">
      {/* Section: TXT Files Inspector */}
      <section id="txt-files" className="scroll-mt-20">
        <div className="mb-5 flex flex-wrap items-end justify-between gap-4 border-b border-slate-200 pb-4">
          <div>
            <h2 className="font-display text-2xl font-bold text-slate-900">ملفات TXT المحلية في تطبيق العارض</h2>
            <p className="mt-1 text-sm text-slate-600">
              يقرأ العارض القطع النصية والتحديثات الفورية من Firestore ويُنشئ ملفات TXT المحلية التالية.
            </p>
          </div>
          <div className="flex items-center gap-1 rounded-xl bg-slate-200/70 p-1">
            {(['calls', 'sms', 'contacts'] as SectionKey[]).map((key) => (
              <button
                key={key}
                type="button"
                onClick={() => setSelectedFile(key)}
                className={`rounded-lg px-3 py-1.5 font-mono text-xs font-medium transition whitespace-nowrap shrink-0 ${
                  selectedFile === key ? 'bg-white text-slate-900 shadow-sm' : 'text-slate-600 hover:text-slate-900'
                }`}
                dir="ltr"
              >
                {fileNames[key]}
              </button>
            ))}
          </div>
        </div>

        <div className="overflow-hidden rounded-2xl border border-slate-200 bg-white">
          <div className="flex flex-wrap items-center justify-between gap-3 border-b border-slate-200 bg-slate-50 px-5 py-3">
            <div className="flex items-center gap-2 text-xs text-slate-600">
              <FileText className="h-4 w-4 text-slate-500" />
              <span className="font-mono font-medium text-slate-900" dir="ltr">
                filesDir/{fileNames[selectedFile]}
              </span>
              <span aria-hidden="true">·</span>
              <span className="tabular-nums">{lineCount} سطر</span>
              <span aria-hidden="true">·</span>
              <span>ترميز UTF-8</span>
            </div>
            <div className="flex items-center gap-2">
              <button
                type="button"
                disabled={!txtContent}
                onClick={handleCopy}
                className="flex items-center gap-1.5 rounded-lg border border-slate-200 bg-white px-3 py-1.5 text-xs font-medium text-slate-700 transition hover:bg-slate-50 disabled:opacity-40"
              >
                {copied ? <Check className="h-3.5 w-3.5 text-emerald-600" /> : <Copy className="h-3.5 w-3.5" />}
                {copied ? 'تم النسخ' : 'نسخ'}
              </button>
              <button
                type="button"
                disabled={!txtContent}
                onClick={handleDownload}
                className="flex items-center gap-1.5 rounded-lg bg-slate-900 px-3 py-1.5 text-xs font-medium text-white transition hover:bg-slate-800 disabled:opacity-40"
              >
                <Download className="h-3.5 w-3.5" />
                تنزيل
              </button>
            </div>
          </div>

          <pre
            dir="ltr"
            className="max-h-72 overflow-auto bg-[#0F172A] p-5 font-mono text-xs leading-6 text-slate-100 tabular-nums"
          >
            {txtContent || '# بانتظار تسجيل الدخول ورفع النسخة الأولية إلى Firestore...'}
          </pre>
        </div>
      </section>

      {/* Section: Cloud Firestore Architecture */}
      <section id="cloud-schema" className="scroll-mt-20">
        <div className="mb-5 flex flex-wrap items-end justify-between gap-4 border-b border-slate-200 pb-4">
          <div>
            <h2 className="font-display text-2xl font-bold text-slate-900">اتصال Firestore المباشر</h2>
            <p className="mt-1 text-sm text-slate-600">
              مربوط فعلياً بقاعدة بيانات Cloud Firestore مع قواعد أمان تمنع الوصول إلا لصاحب الحساب الموثّق.
            </p>
          </div>
          {uid && engineReady && (
            <button
              type="button"
              disabled={resetBusy}
              onClick={onResetCloud}
              className="flex items-center gap-1.5 rounded-xl border border-red-200 bg-white px-3.5 py-2 text-xs font-semibold text-red-700 transition hover:bg-red-50 disabled:opacity-50"
            >
              <Trash2 className="h-3.5 w-3.5" />
              {resetBusy ? 'جارٍ المسح...' : 'مسح النسخة من Firestore'}
            </button>
          )}
        </div>

        <div className="grid gap-6 lg:grid-cols-2">
          <div className="rounded-2xl border border-slate-200 bg-white p-5">
            <div className="mb-3 flex items-center justify-between">
              <div className="flex items-center gap-2">
                <Database className="h-4 w-4 text-blue-600" />
                <h3 className="font-display text-base font-bold text-slate-900">المسارات الحية في Firestore</h3>
              </div>
              <span className="font-mono text-xs text-slate-500 tabular-nums" dir="ltr">
                epoch: {epoch}
              </span>
            </div>

            <div className="mb-3 space-y-1 text-xs text-slate-600">
              <p>
                المشروع:{' '}
                <span className="font-mono text-slate-900" dir="ltr">
                  {FIREBASE_PROJECT_INFO.projectId}
                </span>
              </p>
              <p>
                معرّف القاعدة:{' '}
                <span className="font-mono text-slate-900" dir="ltr">
                  {FIREBASE_PROJECT_INFO.databaseId}
                </span>
              </p>
            </div>

            <pre dir="ltr" className="overflow-x-auto rounded-xl bg-slate-900 p-4 font-mono text-xs leading-6 text-slate-100">
{`users/${uidDisplay}/
├── meta/state
│   ├── epoch: ${engineReady ? epoch : 0}
│   └── parts: { calls: ${callsCount > 0 ? 1 : 0}, sms: ${smsCount > 0 ? 1 : 0}, contacts: ${contactsCount > 0 ? 1 : 0} }
├── files/
│   ├── ${epoch}_calls_0
│   ├── ${epoch}_sms_0
│   └── ${epoch}_contacts_0
└── updates/ (${updatesCount} سجل متزامن · ${pendingUpdates.length} معلق محلياً)`}
            </pre>

            {pendingUpdates.length > 0 && (
              <div className="mt-4 rounded-xl border border-amber-200 bg-amber-50 p-3.5">
                <p className="text-xs font-semibold text-amber-900">
                  قائمة الانتظار المحلية في source-app ({pendingUpdates.length} عناصر)
                </p>
                <ul className="mt-2 space-y-1 font-mono text-[11px] text-amber-800" dir="ltr">
                  {pendingUpdates.map((item) => (
                    <li key={item.id} className="truncate">
                      [{item.section}] {item.line}
                    </li>
                  ))}
                </ul>
              </div>
            )}
          </div>

          <div className="rounded-2xl border border-slate-200 bg-white p-5">
            <h3 className="mb-3 font-display text-base font-bold text-slate-900">ملخص قواعد الأمان المنشورة</h3>
            <pre dir="ltr" className="overflow-x-auto rounded-xl bg-slate-900 p-4 font-mono text-xs leading-6 text-emerald-300">
{`match /users/{uid}/meta/state {
  allow get: if isOwner(uid) && isValidId(uid);
  allow create, update: if isOwner(uid) && isVerifiedUser()
    && isValidMetaState(incoming(), uid);
}
match /users/{uid}/files/{fileId} {
  allow get, list: if isOwner(uid);
  allow create: if isOwner(uid) && isVerifiedUser()
    && isValidFileChunk(incoming(), uid);
}
match /users/{uid}/updates/{updateId} {
  allow get, list: if isOwner(uid);
  allow create: if isOwner(uid) && isVerifiedUser()
    && isValidUpdateLine(incoming(), uid);
}`}
            </pre>
            <div className="mt-4 space-y-1.5 text-xs leading-relaxed text-slate-600">
              <p>تم نشر القواعد الكاملة في `firestore.rules` مع التحقق من الهوية، والأحجام، والطوابع الزمنية للخادم.</p>
              <p>النسخ الاحتياطي لا يستخدم Firebase Storage ويعمل مباشرة عبر مستندات Firestore.</p>
            </div>
          </div>
        </div>
      </section>

      {/* Section: Project & APK Build Guide */}
      <section id="build-guide" className="scroll-mt-20">
        <div className="mb-5 border-b border-slate-200 pb-4">
          <h2 className="font-display text-2xl font-bold text-slate-900">ربط تطبيقي الأندرويد بنفس المشروع</h2>
          <p className="mt-1 text-sm text-slate-600">
            إذا أردت ربط تطبيقي الأندرويد (`source-app` و`viewer-app`) بنفس مشروع Firebase أعلاه، أضفهما في Firebase Console.
          </p>
        </div>

        <div className="grid gap-6 md:grid-cols-3">
          <div className="rounded-2xl border border-slate-200 bg-white p-5">
            <p className="text-xs font-semibold text-slate-500">الوحدة الأولى</p>
            <h3 className="mt-1 font-display text-lg font-bold text-slate-900">source-app</h3>
            <p className="mt-1 font-mono text-xs text-blue-600" dir="ltr">
              com.backup.source
            </p>
            <p className="mt-3 text-xs leading-relaxed text-slate-600">
              تقرأ ContentResolver للرسائل والمكالمات وجهات الاتصال وترفعها مباشرة إلى `users/&#123;uid&#125;/...`.
            </p>
          </div>

          <div className="rounded-2xl border border-slate-200 bg-white p-5">
            <p className="text-xs font-semibold text-slate-500">الوحدة الثانية</p>
            <h3 className="mt-1 font-display text-lg font-bold text-slate-900">viewer-app</h3>
            <p className="mt-1 font-mono text-xs text-blue-600" dir="ltr">
              com.backup.viewer
            </p>
            <p className="mt-3 text-xs leading-relaxed text-slate-600">
              تستمع لتحديثات Firestore لحظياً عبر SnapshotListener وتعرضها وتصدّرها كملفات TXT.
            </p>
          </div>

          <div className="rounded-2xl border border-slate-200 bg-white p-5">
            <div className="flex items-center gap-2 text-xs font-semibold text-slate-500">
              <FolderGit2 className="h-4 w-4 text-slate-600" />
              <span>GitHub Actions</span>
            </div>
            <h3 className="mt-1 font-display text-lg font-bold text-slate-900">بناء حزم APK</h3>
            <p className="mt-1 font-mono text-xs text-slate-500" dir="ltr">
              .github/workflows/build.yml
            </p>
            <p className="mt-3 text-xs leading-relaxed text-slate-600">
              نزّل `google-services.json` لمشروع `{FIREBASE_PROJECT_INFO.projectId}` وضعه في جذر المستودع لبناء حزم APK.
            </p>
          </div>
        </div>
      </section>
    </div>
  );
};
