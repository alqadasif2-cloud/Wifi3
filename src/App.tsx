import React, { useEffect, useMemo, useState } from 'react';
import { User } from 'firebase/auth';
import {
  LogIn,
  MailPlus,
  PhoneCall,
  RefreshCw,
  Router,
  UserPlus,
  Wifi,
  WifiOff,
} from 'lucide-react';
import { AuthPanel } from './components/AuthPanel';
import { InspectorPanel } from './components/InspectorPanel';
import { SourcePhone } from './components/SourcePhone';
import { ViewerPhone } from './components/ViewerPhone';
import { createInitialRecords } from './data/initialRecords';
import {
  MetaStateDoc,
  clearUserBackup,
  getSavedUsername,
  loadInitialFilesForEpoch,
  pushIncrementalUpdate,
  saveUsername,
  signInWithGoogle,
  signInWithUsernamePassword,
  signOutFirebase,
  subscribeAuth,
  subscribeBackupMeta,
  subscribeBackupUpdates,
  uploadInitialEpoch,
} from './firebase';
import {
  BackupRecord,
  PendingUpdate,
  PermissionsState,
  SectionKey,
  buildCallDetails,
  formatStamp,
  recordToLine,
} from './types/backup';

const SAMPLE_CALLS = [
  { kind: 'واردة', a: '+966 55 819 0421', b: 'عبدالله الغامدي', c: '92ث', numberType: 'جوال', features: ['صوت HD'], location: 'الرياض', country: 'SA' },
  { kind: 'فائتة', a: '+966 53 402 7718', b: 'مكتب الهندسة', c: '0ث', numberType: 'عمل', features: [], location: 'جدة', country: 'SA' },
  { kind: 'صادرة', a: '+966 50 119 4502', b: 'الوالد', c: '245ث', numberType: 'جوال', features: ['مكالمة Wi-Fi'], location: 'مكة المكرمة', country: 'SA' },
];

const SAMPLE_SMS = [
  { kind: 'واردة', a: 'MadaPay', c: '', b: 'عملية شراء بمبلغ 85.00 ر.س لدى متجر التموينات.' },
  { kind: 'مرسلة', a: '+966 55 248 9104', c: 'أحمد المنصور', b: 'تم تأكيد الموعد غداً الساعة 10 صباحاً.' },
  { kind: 'واردة', a: 'Absher', c: '', b: 'رمز التحقق المؤقت لتسجيل الدخول هو 4918.' },
];

const SAMPLE_CONTACTS = [
  { a: 'طارق الزهراني', b: '+966 58 204 9913' },
  { a: 'فهد الدوسري', b: '+966 59 773 1024' },
  { a: 'نورة القحطاني', b: '+966 54 618 3305' },
];

export default function App() {
  const [authReady, setAuthReady] = useState(false);
  const [user, setUser] = useState<User | null>(null);
  const [authBusy, setAuthBusy] = useState(false);
  const [authError, setAuthError] = useState<string | null>(null);
  const [username, setUsername] = useState<string>(() => getSavedUsername());

  const [metaState, setMetaState] = useState<MetaStateDoc | null>(null);
  const [initialFileRecords, setInitialFileRecords] = useState<BackupRecord[]>([]);
  const [liveUpdateRecords, setLiveUpdateRecords] = useState<BackupRecord[]>([]);
  const [localRecords, setLocalRecords] = useState<BackupRecord[]>(() => createInitialRecords());
  const [loadedEpochKey, setLoadedEpochKey] = useState<string>('');
  const [asyncError, setAsyncError] = useState<Error | null>(null);

  const [permissions, setPermissions] = useState<PermissionsState>({
    calls: true,
    sms: true,
    contacts: true,
  });

  const [isOnline, setIsOnline] = useState(true);
  const [mikrotikConnected, setMikrotikConnected] = useState(false);
  const [batteryExempt, setBatteryExempt] = useState(true);
  const [syncBusy, setSyncBusy] = useState(false);
  const [resetBusy, setResetBusy] = useState(false);

  const [queuedRecords, setQueuedRecords] = useState<BackupRecord[]>([]);
  const [pendingUpdates, setPendingUpdates] = useState<PendingUpdate[]>([]);
  const [lastSyncTime, setLastSyncTime] = useState(() => new Date().toTimeString().slice(0, 8));

  const [activePhoneTab, setActivePhoneTab] = useState<'both' | 'source' | 'viewer'>('both');
  const [eventCounter, setEventCounter] = useState(0);
  const [toast, setToast] = useState<string | null>(null);

  if (asyncError) {
    throw asyncError;
  }

  const showToast = (msg: string) => {
    setToast(msg);
    setTimeout(() => {
      setToast((prev) => (prev === msg ? null : prev));
    }, 2800);
  };

  const nowTimeStr = () => new Date().toTimeString().slice(0, 8);

  // Subscribe to Firebase Auth
  useEffect(() => {
    const unsub = subscribeAuth((u) => {
      setUser(u);
      setAuthReady(true);
      if (!u) {
        setMetaState(null);
        setInitialFileRecords([]);
        setLiveUpdateRecords([]);
        setLoadedEpochKey('');
        setQueuedRecords([]);
        setPendingUpdates([]);
      }
    });
    return unsub;
  }, []);

  const uid = user?.uid ?? null;

  // Subscribe to Firestore meta/state when authenticated
  useEffect(() => {
    if (!authReady || !uid) return;
    return subscribeBackupMeta(
      uid,
      (meta) => {
        setMetaState(meta);
        if (meta) {
          setLastSyncTime(nowTimeStr());
        } else {
          setInitialFileRecords([]);
          setLiveUpdateRecords([]);
          setLoadedEpochKey('');
        }
      },
      (err) => setAsyncError(err)
    );
  }, [authReady, uid]);

  const activeEpoch = metaState?.epoch ?? 0;
  const partsCalls = metaState?.parts.calls ?? 0;
  const partsSms = metaState?.parts.sms ?? 0;
  const partsContacts = metaState?.parts.contacts ?? 0;

  // Load initial file chunks once per epoch
  useEffect(() => {
    if (!authReady || !uid || activeEpoch <= 0) return;
    const key = `${uid}:${activeEpoch}:${partsCalls}:${partsSms}:${partsContacts}`;
    if (key === loadedEpochKey) return;

    let cancelled = false;
    loadInitialFilesForEpoch(uid, activeEpoch, {
      calls: partsCalls,
      sms: partsSms,
      contacts: partsContacts,
    })
      .then((recs) => {
        if (!cancelled) {
          setInitialFileRecords(recs);
          setLoadedEpochKey(key);
          setLastSyncTime(nowTimeStr());
        }
      })
      .catch((err) => {
        if (!cancelled) {
          setAsyncError(err instanceof Error ? err : new Error(String(err)));
        }
      });

    return () => {
      cancelled = true;
    };
  }, [authReady, uid, activeEpoch, partsCalls, partsSms, partsContacts, loadedEpochKey]);

  // Subscribe to incremental updates in Firestore for activeEpoch
  useEffect(() => {
    if (!authReady || !uid || activeEpoch <= 0) return;
    return subscribeBackupUpdates(
      uid,
      activeEpoch,
      (recs) => {
        setLiveUpdateRecords(recs);
        setLastSyncTime(nowTimeStr());
      },
      (err) => setAsyncError(err)
    );
  }, [authReady, uid, activeEpoch]);

  const activeRecords = useMemo(
    () => (uid ? [...initialFileRecords, ...liveUpdateRecords] : localRecords),
    [uid, initialFileRecords, liveUpdateRecords, localRecords]
  );

  const epochReady = uid ? Boolean(metaState && metaState.epoch > 0) : true;

  const handleUpdateUsername = (next: string) => {
    const saved = saveUsername(next);
    setUsername(saved);
    showToast(`تم حفظ اسم المستخدم: ${saved}`);
  };

  const formatAuthError = (err: unknown): string => {
    const raw = err instanceof Error ? err.message : String(err);
    if (raw.includes('operation-not-allowed')) {
      return 'يرجى تفعيل Email/Password في Firebase Console أولاً';
    }
    if (raw.includes('invalid-credential') || raw.includes('wrong-password') || raw.includes('user-not-found')) {
      return 'اسم المستخدم أو كلمة المرور غير صحيحة';
    }
    if (raw.includes('email-already-in-use')) {
      return 'اسم المستخدم مسجّل مسبقاً — جرّب تسجيل الدخول أو اختر اسماً آخر';
    }
    if (raw.includes('weak-password')) {
      return 'كلمة المرور ضعيفة — استخدم 6 أحرف على الأقل';
    }
    if (raw.includes('too-many-requests')) {
      return 'تم تجاوز عدد المحاولات المسموح — انتظر قليلاً ثم أعد المحاولة';
    }
    if (raw.includes('popup-closed-by-user') || raw.includes('cancelled-popup-request')) {
      return 'تم إغلاق نافذة Google قبل إتمام تسجيل الدخول';
    }
    if (raw.includes('popup-blocked')) {
      return 'تم حظر النافذة المنبثقة من المتصفح — اسمح بالنوافذ المنبثقة وأعد المحاولة';
    }
    return raw || 'تعذر إتمام عملية المصادقة';
  };

  const handleGoogleLogin = async () => {
    setAuthBusy(true);
    setAuthError(null);
    try {
      const signedUser = await signInWithGoogle();
      showToast(`تم ربط المزامنة السحابية (${signedUser.displayName || signedUser.email || 'Google'})`);
    } catch (err) {
      const localized = formatAuthError(err);
      setAuthError(localized);
      showToast(localized);
    } finally {
      setAuthBusy(false);
    }
  };

  const handleLogout = async () => {
    await signOutFirebase();
    setAuthError(null);
    showToast(`تم تسجيل الخروج من السحابة — التطبيق مستمر محلياً باسم ${username}`);
  };

  const handlePasswordAuth = async (
    targetUsername: string,
    targetPassword: string,
    createAccount: boolean
  ) => {
    const u = targetUsername.trim();
    if (!u) {
      setAuthError('أدخل اسم المستخدم');
      return;
    }
    if (targetPassword.length < 6) {
      setAuthError('كلمة المرور يجب أن تكون 6 أحرف على الأقل');
      return;
    }
    setAuthBusy(true);
    setAuthError(null);
    try {
      await signInWithUsernamePassword(u, targetPassword, createAccount);
      setUsername(u);
      showToast(createAccount ? `تم إنشاء الحساب (${u}) والربط بـ Firebase` : `تم تسجيل الدخول (${u})`);
    } catch (err) {
      const localized = formatAuthError(err);
      setAuthError(localized);
      showToast(localized);
    } finally {
      setAuthBusy(false);
    }
  };

  const handleTogglePermission = (key: keyof PermissionsState) => {
    setPermissions((prev) => ({ ...prev, [key]: !prev[key] }));
  };

  const flushQueueToFirestore = async (targetUid: string, targetEpoch: number) => {
    if (queuedRecords.length === 0) return;
    setSyncBusy(true);
    try {
      for (const rec of queuedRecords) {
        await pushIncrementalUpdate(targetUid, targetEpoch, rec);
      }
      const count = queuedRecords.length;
      setQueuedRecords([]);
      setPendingUpdates([]);
      setLastSyncTime(nowTimeStr());
      showToast(`تم رفع ${count} تحديث معلق إلى Firestore`);
    } catch (err) {
      setAsyncError(err instanceof Error ? err : new Error(String(err)));
    } finally {
      setSyncBusy(false);
    }
  };

  const handleToggleOnline = async () => {
    const nextOnline = !isOnline;
    setIsOnline(nextOnline);
    if (nextOnline) {
      if (uid && epochReady && queuedRecords.length > 0) {
        await flushQueueToFirestore(uid, activeEpoch);
      } else if (!uid && queuedRecords.length > 0) {
        const count = queuedRecords.length;
        setLocalRecords((prev) => [...prev, ...queuedRecords]);
        setQueuedRecords([]);
        setPendingUpdates([]);
        setLastSyncTime(nowTimeStr());
        showToast(`تمت مزامنة ${count} تحديث معلق`);
      } else {
        setLastSyncTime(nowTimeStr());
        showToast('عاد الاتصال بالإنترنت');
      }
    } else {
      showToast('تم تفعيل وضع عدم الاتصال — التغييرات الجديدة ستُحفظ محلياً');
    }
  };

  const handleSyncNow = async () => {
    if (!isOnline) {
      showToast('لا يوجد اتصال بالإنترنت — ستُرفع التغييرات عند عودته');
      return;
    }

    if (!uid) {
      if (queuedRecords.length > 0) {
        const count = queuedRecords.length;
        setLocalRecords((prev) => [...prev, ...queuedRecords]);
        setQueuedRecords([]);
        setPendingUpdates([]);
        setLastSyncTime(nowTimeStr());
        showToast(`تمت مزامنة ${count} تحديث محلي`);
      } else {
        setLastSyncTime(nowTimeStr());
        showToast(`البيانات محدثة لحساب ${username}`);
      }
      return;
    }

    setSyncBusy(true);
    try {
      if (!epochReady) {
        const seed = createInitialRecords();
        await uploadInitialEpoch(uid, 1, seed);
        setLastSyncTime(nowTimeStr());
        showToast('تم رفع النسخة الأولية إلى Firestore');
      } else if (queuedRecords.length > 0) {
        await flushQueueToFirestore(uid, activeEpoch);
      } else {
        setLastSyncTime(nowTimeStr());
        showToast('البيانات متزامنة مع Firestore');
      }
    } catch (err) {
      setAsyncError(err instanceof Error ? err : new Error(String(err)));
    } finally {
      setSyncBusy(false);
    }
  };

  const simulateEvent = async (section: SectionKey) => {
    if (!permissions[section]) {
      showToast('الصلاحية لهذا القسم مرفوضة في التطبيق الأول');
      return;
    }
    if (uid && !epochReady) {
      showToast('اضغط "رفع النسخة الأولية الآن" أولاً لإنشاء epoch في Firestore');
      return;
    }

    const idx = eventCounter;
    setEventCounter((c) => c + 1);
    const stamp = formatStamp(new Date());

    let newRec: BackupRecord;
    if (section === 'calls') {
      const sample = SAMPLE_CALLS[idx % SAMPLE_CALLS.length];
      newRec = {
        id: `sim-call-${Date.now()}-${idx}`,
        section: 'calls',
        date: stamp,
        kind: sample.kind,
        a: sample.a,
        b: sample.b,
        c: sample.c,
        d: buildCallDetails(stamp, sample.kind, sample.c, {
          numberType: sample.numberType,
          features: sample.features,
          location: sample.location,
          country: sample.country,
        }),
      };
    } else if (section === 'sms') {
      const sample = SAMPLE_SMS[idx % SAMPLE_SMS.length];
      newRec = {
        id: `sim-sms-${Date.now()}-${idx}`,
        section: 'sms',
        date: stamp,
        kind: sample.kind,
        a: sample.a,
        b: sample.b,
        c: sample.c,
      };
    } else {
      const sample = SAMPLE_CONTACTS[idx % SAMPLE_CONTACTS.length];
      newRec = {
        id: `sim-contact-${Date.now()}-${idx}`,
        section: 'contacts',
        date: '',
        kind: '',
        a: sample.a,
        b: sample.b,
        c: '',
      };
    }

    if (isOnline) {
      if (uid) {
        try {
          await pushIncrementalUpdate(uid, activeEpoch, newRec);
          setLastSyncTime(nowTimeStr());
          showToast(
            section === 'calls'
              ? 'تم إرسال مكالمة جديدة إلى Firestore'
              : section === 'sms'
                ? 'تم إرسال رسالة جديدة إلى Firestore'
                : 'تم إرسال جهة اتصال جديدة إلى Firestore'
          );
        } catch (err) {
          setAsyncError(err instanceof Error ? err : new Error(String(err)));
        }
      } else {
        setLocalRecords((prev) => [...prev, newRec]);
        setLastSyncTime(nowTimeStr());
        showToast(
          section === 'calls'
            ? 'تمت إضافة مكالمة جديدة إلى السجل'
            : section === 'sms'
              ? 'تمت إضافة رسالة جديدة إلى السجل'
              : 'تمت إضافة جهة اتصال جديدة إلى السجل'
        );
      }
    } else {
      setQueuedRecords((prev) => [...prev, newRec]);
      setPendingUpdates((prev) => [
        ...prev,
        {
          id: newRec.id,
          epoch: activeEpoch || 1,
          section,
          line: recordToLine(newRec),
          ts: Date.now(),
        },
      ]);
      showToast('تم حفظ الحدث محلياً في قائمة الانتظار (بلا إنترنت)');
    }
  };

  const handleResetCloud = async () => {
    if (!uid) return;
    setResetBusy(true);
    try {
      await clearUserBackup(uid);
      setInitialFileRecords([]);
      setLiveUpdateRecords([]);
      setMetaState(null);
      setLoadedEpochKey('');
      setQueuedRecords([]);
      setPendingUpdates([]);
      showToast('تم مسح النسخة الاحتياطية من Firestore');
    } catch (err) {
      setAsyncError(err instanceof Error ? err : new Error(String(err)));
    } finally {
      setResetBusy(false);
    }
  };

  const viewerEngineStatus = !uid
    ? isOnline
      ? `متصل (${username}) • ${lastSyncTime}`
      : `بلا إنترنت (${username}) • ${lastSyncTime}`
    : !epochReady
      ? 'بانتظار النسخة الأولى من الهاتف...'
      : isOnline
        ? `متصل • ${lastSyncTime}`
        : `آخر تحديث • ${lastSyncTime}`;

  if (!authReady) {
    return (
      <div className="flex min-h-screen items-center justify-center bg-[#F4F6FA] text-sm text-slate-600">
        جارٍ التحقق من الاتصال مع Firebase...
      </div>
    );
  }

  return (
    <div className="min-h-screen bg-[#F4F6FA] text-slate-900">
      {/* 3-Zone Top Bar Contract */}
      <header className="sticky top-0 z-30 border-b border-slate-200 bg-white/95 backdrop-blur-md">
        <div className="mx-auto flex max-w-7xl items-center justify-between gap-8 px-6 py-3.5">
          <a href="#live-preview" className="font-display text-lg font-bold tracking-tight text-slate-900 whitespace-nowrap shrink-0">
            BackupSystem
          </a>

          <nav className="hidden items-center gap-6 text-sm font-medium text-slate-600 md:flex">
            <a href="#live-preview" className="transition-colors hover:text-slate-900 whitespace-nowrap shrink-0">
              المعاينة الحية
            </a>
            <a href="#txt-files" className="transition-colors hover:text-slate-900 whitespace-nowrap shrink-0">
              ملفات TXT
            </a>
            <a href="#cloud-schema" className="transition-colors hover:text-slate-900 whitespace-nowrap shrink-0">
              بنية السحابة
            </a>
            <a href="#build-guide" className="transition-colors hover:text-slate-900 whitespace-nowrap shrink-0">
              دليل البناء
            </a>
          </nav>

          <div className="shrink-0">
            {!user ? (
              <button
                type="button"
                disabled={authBusy}
                onClick={handleGoogleLogin}
                className="flex items-center gap-1.5 rounded-xl bg-[#2563EB] px-4 py-2 text-xs font-semibold text-white transition hover:bg-blue-700 disabled:opacity-50 whitespace-nowrap shrink-0"
              >
                <LogIn className="h-3.5 w-3.5" />
                ربط السحابة (Google)
              </button>
            ) : (
              <button
                type="button"
                onClick={() => simulateEvent('sms')}
                className="rounded-xl bg-[#2563EB] px-4 py-2 text-xs font-semibold text-white transition hover:bg-blue-700 whitespace-nowrap shrink-0"
              >
                إرسال رسالة إلى Firestore
              </button>
            )}
          </div>
        </div>
      </header>

      {/* Main Content */}
      <main className="mx-auto max-w-7xl px-4 py-8 sm:px-6 lg:px-8">
        {/* Hero & Authentication Section */}
        <section id="live-preview" className="scroll-mt-20">
          <div className="grid grid-cols-1 items-stretch gap-8 lg:grid-cols-12">
            {/* Editorial Overview Column */}
            <div className="flex flex-col justify-between rounded-2xl border border-slate-200 bg-white p-7 sm:p-9 lg:col-span-7">
              <div>
                <div className="mb-3 flex flex-wrap items-center gap-2 text-xs text-slate-500">
                  <span>اسم مستخدم واحد</span>
                  <span aria-hidden="true">·</span>
                  <span>مزامنة لحظية عبر Firestore</span>
                  <span aria-hidden="true">·</span>
                  <span className="font-mono font-semibold text-slate-800" dir="ltr">
                    {username}
                  </span>
                </div>

                <h1 className="font-display text-3xl font-bold tracking-tight text-slate-900 sm:text-4xl [text-wrap:balance]">
                  نظام النسخ الاحتياطي المباشر
                </h1>

                <p className="mt-3 max-w-xl text-sm leading-relaxed text-slate-600 sm:text-base">
                  {user
                    ? epochReady
                      ? `التطبيقان متصلان الآن بحساب (${username}) في Firestore. أي حدث يُرفع من الهاتف يصل لحظياً إلى العارض والويب.`
                      : `تم الدخول بحساب (${username}). اضغط "رفع النسخة الأولية الآن" أو ابدأ المزامنة من الهاتف.`
                    : 'سجّل الدخول أو أنشئ حساباً جديداً لربط الهاتف المرسل وتطبيق العارض ولوحة الويب بنفس قاعدة البيانات السحابية.'}
                </p>
              </div>

              {/* Clean 3-Step Workflow Strip */}
              <div className="mt-8 grid grid-cols-1 gap-4 border-t border-slate-100 pt-6 sm:grid-cols-3">
                <div>
                  <p className="font-mono text-xs font-semibold text-[#2563EB] tabular-nums">01.</p>
                  <p className="mt-1 text-xs font-bold text-slate-900">توثيق الحساب</p>
                  <p className="mt-0.5 text-xs leading-relaxed text-slate-500">
                    تسجيل سريع باسم المستخدم أو حساب Google.
                  </p>
                </div>
                <div>
                  <p className="font-mono text-xs font-semibold text-[#2563EB] tabular-nums">02.</p>
                  <p className="mt-1 text-xs font-bold text-slate-900">النسخة الأولية</p>
                  <p className="mt-0.5 text-xs leading-relaxed text-slate-500">
                    رفع سجل المكالمات والرسائل وجهات الاتصال.
                  </p>
                </div>
                <div>
                  <p className="font-mono text-xs font-semibold text-[#2563EB] tabular-nums">03.</p>
                  <p className="mt-1 text-xs font-bold text-slate-900">معاينة وتصدير TXT</p>
                  <p className="mt-0.5 text-xs leading-relaxed text-slate-500">
                    استقبال فوري في العارض وتوليد ملفات نصية.
                  </p>
                </div>
              </div>
            </div>

            {/* Dedicated Registration / Login Panel */}
            <div className="lg:col-span-5">
              <AuthPanel
                user={user}
                username={username}
                authBusy={authBusy}
                authError={authError}
                epochReady={epochReady}
                syncBusy={syncBusy}
                isOnline={isOnline}
                onClearError={() => setAuthError(null)}
                onPasswordAuth={handlePasswordAuth}
                onGoogleLogin={handleGoogleLogin}
                onLogout={handleLogout}
                onSyncNow={handleSyncNow}
              />
            </div>
          </div>

          {/* Simulator Workspace Control Bar */}
          <div className="mt-8 flex flex-wrap items-center justify-between gap-3 rounded-2xl border border-slate-200 bg-white px-4 py-3">
            <div className="flex flex-wrap items-center gap-2">
              <button
                type="button"
                onClick={() => simulateEvent('calls')}
                className="flex items-center gap-1.5 rounded-xl bg-slate-100 px-3 py-2 text-xs font-medium text-slate-800 transition hover:bg-slate-200 whitespace-nowrap shrink-0"
              >
                <PhoneCall className="h-3.5 w-3.5 text-blue-600" />
                مكالمة جديدة
              </button>
              <button
                type="button"
                onClick={() => simulateEvent('sms')}
                className="flex items-center gap-1.5 rounded-xl bg-slate-100 px-3 py-2 text-xs font-medium text-slate-800 transition hover:bg-slate-200 whitespace-nowrap shrink-0"
              >
                <MailPlus className="h-3.5 w-3.5 text-emerald-600" />
                رسالة جديدة
              </button>
              <button
                type="button"
                onClick={() => simulateEvent('contacts')}
                className="flex items-center gap-1.5 rounded-xl bg-slate-100 px-3 py-2 text-xs font-medium text-slate-800 transition hover:bg-slate-200 whitespace-nowrap shrink-0"
              >
                <UserPlus className="h-3.5 w-3.5 text-violet-600" />
                جهة اتصال
              </button>
            </div>

            <div className="flex flex-wrap items-center gap-2">
              <button
                type="button"
                onClick={() => {
                  setMikrotikConnected((prev) => {
                    const next = !prev;
                    showToast(
                      next
                        ? 'تم الاتصال بشبكة مايكروتك — تم فتح صفحة كروت الشبكة داخل التطبيق 1'
                        : 'تم فصل شبكة مايكروتك — ظهرت الواجهة الزرقاء في التطبيق 1'
                    );
                    return next;
                  });
                }}
                className={`flex items-center gap-1.5 rounded-xl px-3 py-2 text-xs font-semibold transition whitespace-nowrap shrink-0 ${
                  mikrotikConnected
                    ? 'bg-blue-50 text-blue-800 hover:bg-blue-100'
                    : 'bg-slate-100 text-slate-700 hover:bg-slate-200'
                }`}
              >
                <Router className="h-3.5 w-3.5" />
                {mikrotikConnected ? 'شبكة مايكروتك: متصلة' : 'شبكة مايكروتك: غير متصلة'}
              </button>

              <button
                type="button"
                onClick={handleToggleOnline}
                className={`flex items-center gap-1.5 rounded-xl px-3 py-2 text-xs font-semibold transition whitespace-nowrap shrink-0 ${
                  isOnline
                    ? 'bg-emerald-50 text-emerald-800 hover:bg-emerald-100'
                    : 'bg-amber-100 text-amber-900 hover:bg-amber-200'
                }`}
              >
                {isOnline ? <Wifi className="h-3.5 w-3.5" /> : <WifiOff className="h-3.5 w-3.5" />}
                {isOnline ? 'الإنترنت متصل' : `بلا إنترنت (${pendingUpdates.length})`}
              </button>

              <button
                type="button"
                disabled={syncBusy}
                onClick={handleSyncNow}
                className="flex items-center gap-1.5 rounded-xl bg-slate-900 px-3.5 py-2 text-xs font-medium text-white transition hover:bg-slate-800 disabled:opacity-50 whitespace-nowrap shrink-0"
              >
                <RefreshCw className={`h-3.5 w-3.5 ${syncBusy ? 'animate-spin' : ''}`} />
                مزامنة
              </button>
            </div>
          </div>

          {/* Mobile View Toggle (for < lg screens) */}
          <div className="mt-6 flex justify-center lg:hidden">
            <div className="inline-flex rounded-xl bg-slate-200/80 p-1">
              <button
                type="button"
                onClick={() => setActivePhoneTab('source')}
                className={`rounded-lg px-4 py-1.5 text-xs font-semibold transition whitespace-nowrap shrink-0 ${
                  activePhoneTab === 'source' ? 'bg-white text-slate-900 shadow-sm' : 'text-slate-600'
                }`}
              >
                التطبيق الأول (المرسل)
              </button>
              <button
                type="button"
                onClick={() => setActivePhoneTab('viewer')}
                className={`rounded-lg px-4 py-1.5 text-xs font-semibold transition whitespace-nowrap shrink-0 ${
                  activePhoneTab === 'viewer' ? 'bg-white text-slate-900 shadow-sm' : 'text-slate-600'
                }`}
              >
                التطبيق الثاني (العارض)
              </button>
              <button
                type="button"
                onClick={() => setActivePhoneTab('both')}
                className={`rounded-lg px-4 py-1.5 text-xs font-semibold transition whitespace-nowrap shrink-0 ${
                  activePhoneTab === 'both' ? 'bg-white text-slate-900 shadow-sm' : 'text-slate-600'
                }`}
              >
                كلاهما
              </button>
            </div>
          </div>

          {/* Dual Phone Preview Stage */}
          <div className="mt-8 rounded-3xl border border-slate-200 bg-white/70 p-6 sm:p-10">
            <div className="grid grid-cols-1 items-start justify-items-center gap-10 lg:grid-cols-2">
              <div className={activePhoneTab === 'viewer' ? 'hidden lg:block w-full' : 'w-full'}>
                <SourcePhone
                  username={username}
                  cloudConnected={Boolean(user)}
                  authBusy={authBusy}
                  permissions={permissions}
                  isOnline={isOnline}
                  mikrotikConnected={mikrotikConnected}
                  pendingCount={pendingUpdates.length}
                  lastSyncTime={lastSyncTime}
                  epochReady={epochReady}
                  batteryExempt={batteryExempt}
                  syncBusy={syncBusy}
                  onUpdateUsername={handleUpdateUsername}
                  onGoogleLogin={handleGoogleLogin}
                  onDisconnectCloud={handleLogout}
                  onTogglePermission={handleTogglePermission}
                  onToggleMikrotik={() => {
                    setMikrotikConnected((prev) => {
                      const next = !prev;
                      showToast(
                        next
                          ? 'تم الاتصال بشبكة مايكروتك — تم فتح صفحة كروت الشبكة داخل التطبيق 1'
                          : 'تم فصل شبكة مايكروتك — ظهرت الواجهة الزرقاء في التطبيق 1'
                      );
                      return next;
                    });
                  }}
                  onSyncNow={handleSyncNow}
                  onToggleBatteryExempt={() => {
                    setBatteryExempt((v) => !v);
                    showToast(!batteryExempt ? 'تم تفعيل استثناء البطارية' : 'تم إلغاء استثناء البطارية');
                  }}
                />
              </div>

              <div className={activePhoneTab === 'source' ? 'hidden lg:block w-full' : 'w-full'}>
                <ViewerPhone
                  username={username}
                  records={activeRecords}
                  engineReady={epochReady}
                  engineStatus={viewerEngineStatus}
                  isOnline={isOnline}
                  onNotify={showToast}
                />
              </div>
            </div>
          </div>
        </section>

        {/* Inspector & Architecture Sections */}
        <div className="mt-14">
          <InspectorPanel
            records={activeRecords}
            pendingUpdates={pendingUpdates}
            uid={uid}
            username={username}
            epoch={activeEpoch || 1}
            engineReady={epochReady}
            updatesCount={liveUpdateRecords.length}
            resetBusy={resetBusy}
            onResetCloud={handleResetCloud}
            onNotify={showToast}
          />
        </div>
      </main>

      {/* Footer */}
      <footer className="mt-16 border-t border-slate-200 bg-white">
        <div className="mx-auto flex max-w-7xl flex-wrap items-center justify-between gap-4 px-6 py-5 text-xs text-slate-500">
          <span>BackupSystem — متصل مباشرة بـ Firebase Auth & Firestore</span>
          <span className="font-mono" dir="ltr">
            github.com/alqadasif2-cloud/-1
          </span>
        </div>
      </footer>

      {/* Toast Notification */}
      {toast && (
        <div className="fixed bottom-5 left-1/2 z-50 -translate-x-1/2 rounded-xl bg-slate-900 px-4 py-2.5 text-xs font-medium text-white shadow-lg">
          {toast}
        </div>
      )}
    </div>
  );
}
