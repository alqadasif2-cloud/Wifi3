import React, { useMemo, useState } from 'react';
import { User as FirebaseUser } from 'firebase/auth';
import {
  AlertCircle,
  ArrowLeft,
  CheckCircle2,
  Eye,
  EyeOff,
  Hash,
  Loader2,
  Lock,
  LogOut,
  Phone,
  RefreshCw,
  User as UserIcon,
} from 'lucide-react';
import { normalizeUsername } from '../firebase';

interface AuthPanelProps {
  user: FirebaseUser | null;
  username: string;
  authBusy: boolean;
  authError: string | null;
  epochReady: boolean;
  syncBusy: boolean;
  isOnline: boolean;
  onClearError: () => void;
  onPasswordAuth: (
    username: string,
    password: string,
    createAccount: boolean,
    phoneNumber?: string
  ) => Promise<void>;
  onGoogleLogin: () => Promise<void>;
  onLogout: () => Promise<void>;
  onSyncNow: () => Promise<void>;
  registrationStatus?: 'pending' | 'approved' | 'rejected' | 'none';
}

function GoogleMark() {
  return (
    <svg className="h-4 w-4 shrink-0" viewBox="0 0 24 24" aria-hidden="true">
      <path
        fill="#4285F4"
        d="M23.49 12.27c0-.79-.07-1.54-.2-2.27H12v4.3h6.45a5.52 5.52 0 0 1-2.39 3.62v3.01h3.87c2.26-2.08 3.56-5.15 3.56-8.66Z"
      />
      <path
        fill="#34A853"
        d="M12 24c3.24 0 5.95-1.07 7.93-2.91l-3.87-3.01c-1.07.72-2.44 1.15-4.06 1.15-3.12 0-5.77-2.11-6.72-4.95H1.28v3.11A12 12 0 0 0 12 24Z"
      />
      <path
        fill="#FBBC05"
        d="M5.28 14.28A7.2 7.2 0 0 1 4.9 12c0-.79.14-1.56.38-2.28V6.61H1.28A12 12 0 0 0 0 12c0 1.94.46 3.77 1.28 5.39l4-3.11Z"
      />
      <path
        fill="#EA4335"
        d="M12 4.77c1.76 0 3.34.61 4.58 1.8l3.44-3.44C17.95 1.19 15.24 0 12 0A12 12 0 0 0 1.28 6.61l4 3.11c.95-2.84 3.6-4.95 6.72-4.95Z"
      />
    </svg>
  );
}

function evaluatePasswordStrength(password: string): {
  level: 0 | 1 | 2 | 3;
  label: string;
  barClass: string;
  textClass: string;
} {
  if (!password) {
    return { level: 0, label: '6 أحرف على الأقل', barClass: 'bg-slate-200', textClass: 'text-slate-500' };
  }
  if (password.length < 6) {
    return { level: 1, label: 'قصيرة جداً (6 أحرف كحد أدنى)', barClass: 'bg-red-500', textClass: 'text-red-600' };
  }
  const hasMixed = /[A-Z]/.test(password) && /[0-9]/.test(password);
  const isLong = password.length >= 10 || (password.length >= 8 && hasMixed);
  if (isLong) {
    return { level: 3, label: 'قوية ومناسبة', barClass: 'bg-emerald-600', textClass: 'text-emerald-700' };
  }
  return { level: 2, label: 'مقبولة — يُفضل إضافة أرقام أو حروف كبيرة', barClass: 'bg-amber-500', textClass: 'text-amber-700' };
}

export const AuthPanel: React.FC<AuthPanelProps> = ({
  user,
  username,
  authBusy,
  authError,
  epochReady,
  syncBusy,
  isOnline,
  onClearError,
  onPasswordAuth,
  onGoogleLogin,
  onLogout,
  onSyncNow,
  registrationStatus = 'none',
}) => {
  const [mode, setMode] = useState<'login' | 'register'>('login');
  const [inputUsername, setInputUsername] = useState('');
  const [password, setPassword] = useState('');
  const [confirmPassword, setConfirmPassword] = useState('');
  const [confirmName, setConfirmName] = useState('');
  const [phoneNumber, setPhoneNumber] = useState('');
  const [phoneCode, setPhoneCode] = useState('');
  const [showPassword, setShowPassword] = useState(false);
  const [showConfirm, setShowConfirm] = useState(false);
  const [localError, setLocalError] = useState<string | null>(null);

  const normalizedPreview = useMemo(() => normalizeUsername(inputUsername), [inputUsername]);
  const strength = useMemo(() => evaluatePasswordStrength(password), [password]);
  const displayError = localError || authError;

  const switchMode = (nextMode: 'login' | 'register') => {
    setMode(nextMode);
    setLocalError(null);
    onClearError();
  };

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setLocalError(null);
    onClearError();

    const trimmed = inputUsername.trim();
    if (!trimmed) {
      setLocalError('يرجى إدخال اسم المستخدم أولاً');
      return;
    }
    if (!normalizedPreview) {
      setLocalError('اسم المستخدم يجب أن يحتوي على أحرف إنجليزية أو أرقام (a-z, 0-9)');
      return;
    }
    if (password.length < 6) {
      setLocalError('كلمة المرور يجب أن تتكون من 6 أحرف على الأقل');
      return;
    }
    if (mode === 'register' && password !== confirmPassword) {
      setLocalError('كلمتا المرور غير متطابقتين');
      return;
    }
    if (mode === 'register' && !confirmName.trim()) {
      setLocalError('يرجى إدخال تأكيد الاسم');
      return;
    }
    if (mode === 'register' && !phoneNumber.trim()) {
      setLocalError('يرجى إدخال رقم الهاتف');
      return;
    }

    await onPasswordAuth(trimmed, password, mode === 'register', phoneNumber.trim());
    setPassword('');
    setConfirmPassword('');
    setConfirmName('');
    setPhoneCode('');
  };

  if (user) {
    if (registrationStatus === 'pending') {
      return (
        <div className="flex h-full flex-col justify-between rounded-2xl border border-amber-200 bg-amber-50 p-6 shadow-sm">
          <div>
            <p className="text-xs font-bold text-amber-800">بانتظار موافقة المالك</p>
            <h2 className="mt-1.5 font-display text-xl font-bold text-amber-950">
              تم إرسال طلب إنشاء الحساب
            </h2>
            <p className="mt-2 text-xs leading-relaxed text-amber-900">
              وصلت بيانات طلبك (اسم المستخدم ورقم الهاتف) إلى لوحة المالك. سيتم تفعيل حسابك تلقائياً فور موافقة المالك.
            </p>
          </div>
          <button
            type="button"
            onClick={() => void onLogout()}
            className="mt-6 flex items-center justify-center gap-1.5 rounded-xl border border-amber-300 bg-white px-4 py-2.5 text-xs font-semibold text-amber-900 hover:bg-amber-100"
          >
            <LogOut className="h-3.5 w-3.5" />
            تسجيل الخروج
          </button>
        </div>
      );
    }

    if (registrationStatus === 'rejected') {
      return (
        <div className="flex h-full flex-col justify-between rounded-2xl border border-red-200 bg-red-50 p-6 shadow-sm">
          <div>
            <p className="text-xs font-bold text-red-700">تم الرفض</p>
            <h2 className="mt-1.5 font-display text-xl font-bold text-red-950">
              لم تتم الموافقة على طلب الحساب
            </h2>
            <p className="mt-2 text-xs leading-relaxed text-red-800">
              تم رفض طلب إنشاء الحساب من قِبل المالك. يمكنك تسجيل الخروج والمحاولة بحساب آخر.
            </p>
          </div>
          <button
            type="button"
            onClick={() => void onLogout()}
            className="mt-6 flex items-center justify-center gap-1.5 rounded-xl border border-red-300 bg-white px-4 py-2.5 text-xs font-semibold text-red-700 hover:bg-red-100"
          >
            <LogOut className="h-3.5 w-3.5" />
            تسجيل الخروج
          </button>
        </div>
      );
    }

    const accountHandle = user.email?.endsWith('@backup.app')
      ? user.email.replace('@backup.app', '')
      : user.email || username;
    const displayLabel = user.displayName || accountHandle || username;
    const initials = displayLabel.trim().slice(0, 2).toUpperCase();
    const providerLabel = user.providerData.some((p) => p.providerId === 'google.com')
      ? 'حساب Google'
      : 'اسم المستخدم وكلمة المرور';

    return (
      <div className="flex h-full flex-col justify-between rounded-2xl border border-slate-200 bg-white p-6 shadow-[0_14px_34px_-18px_rgba(15,23,42,0.12)]">
        <div>
          <div className="flex items-start justify-between gap-4 border-b border-slate-100 pb-5">
            <div className="flex items-center gap-3.5 min-w-0">
              <div className="flex h-12 w-12 shrink-0 items-center justify-center rounded-xl bg-slate-900 font-display text-base font-bold text-white">
                {initials}
              </div>
              <div className="min-w-0">
                <p className="text-xs font-medium text-emerald-700 flex items-center gap-1.5">
                  <CheckCircle2 className="h-3.5 w-3.5 shrink-0" />
                  <span>الحساب السحابي متصل</span>
                </p>
                <h2 className="mt-0.5 truncate font-display text-lg font-bold text-slate-900" dir="auto">
                  {displayLabel}
                </h2>
              </div>
            </div>
          </div>

          <dl className="mt-5 space-y-3 text-xs">
            <div className="flex items-center justify-between gap-3 py-1">
              <dt className="text-slate-500">معرّف المزامنة</dt>
              <dd className="font-mono font-medium text-slate-900 truncate max-w-[190px]" dir="ltr">
                {accountHandle}
              </dd>
            </div>
            <div className="flex items-center justify-between gap-3 border-t border-slate-100 pt-3">
              <dt className="text-slate-500">طريقة المصادقة</dt>
              <dd className="font-medium text-slate-800">{providerLabel}</dd>
            </div>
            <div className="flex items-center justify-between gap-3 border-t border-slate-100 pt-3">
              <dt className="text-slate-500">حالة قاعدة البيانات</dt>
              <dd className="font-medium text-slate-800">
                {epochReady ? 'نسخة نشطة ومربوطة بـ Firestore' : 'بانتظار رفع النسخة الأولية'}
              </dd>
            </div>
          </dl>
        </div>

        <div className="mt-6 flex flex-col gap-2.5 pt-4 border-t border-slate-100 sm:flex-row">
          <button
            type="button"
            disabled={syncBusy || !isOnline}
            onClick={() => void onSyncNow()}
            className="flex flex-1 items-center justify-center gap-2 rounded-xl bg-[#2563EB] px-4 py-2.5 text-xs font-semibold text-white transition hover:bg-blue-700 focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-[#2563EB] disabled:opacity-50 whitespace-nowrap"
          >
            <RefreshCw className={`h-3.5 w-3.5 ${syncBusy ? 'animate-spin' : ''}`} />
            {epochReady ? 'مزامنة الحساب الآن' : 'رفع النسخة الأولية الآن'}
          </button>

          <button
            type="button"
            onClick={() => void onLogout()}
            className="flex items-center justify-center gap-1.5 rounded-xl border border-slate-300 bg-white px-4 py-2.5 text-xs font-semibold text-slate-700 transition hover:bg-slate-50 hover:text-slate-900 focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-slate-400 whitespace-nowrap"
          >
            <LogOut className="h-3.5 w-3.5" />
            تسجيل الخروج
          </button>
        </div>
      </div>
    );
  }

  return (
    <div className="flex h-full flex-col justify-between rounded-2xl border border-slate-200 bg-white p-6 shadow-[0_14px_34px_-18px_rgba(15,23,42,0.14)]">
      <div>
        {/* Card Heading & Segmented Switch */}
        <div className="flex flex-wrap items-start justify-between gap-3">
          <div>
            <h2 className="font-display text-xl font-bold tracking-tight text-slate-900">
              {mode === 'login' ? 'تسجيل الدخول' : 'إنشاء حساب جديد'}
            </h2>
            <p className="mt-1 text-xs leading-relaxed text-slate-500">
              {mode === 'login'
                ? 'أدخل بياناتك لربط الهاتف المرسل والعارض بالسحابة.'
                : 'اختر اسم مستخدم وكلمة مرور لبدء المزامنة السحابية فوراً.'}
            </p>
          </div>
        </div>

        {/* Mode Switch Tabs */}
        <div
          role="tablist"
          aria-label="وضع المصادقة"
          className="mt-4 grid grid-cols-2 gap-1 rounded-xl bg-slate-100 p-1"
        >
          <button
            type="button"
            role="tab"
            aria-selected={mode === 'login'}
            onClick={() => switchMode('login')}
            className={`min-h-[38px] rounded-lg px-3 py-2 text-xs font-semibold transition whitespace-nowrap ${
              mode === 'login'
                ? 'bg-white text-slate-900 shadow-xs'
                : 'text-slate-600 hover:text-slate-900'
            }`}
          >
            تسجيل الدخول
          </button>
          <button
            type="button"
            role="tab"
            aria-selected={mode === 'register'}
            onClick={() => switchMode('register')}
            className={`min-h-[38px] rounded-lg px-3 py-2 text-xs font-semibold transition whitespace-nowrap ${
              mode === 'register'
                ? 'bg-white text-slate-900 shadow-xs'
                : 'text-slate-600 hover:text-slate-900'
            }`}
          >
            إنشاء حساب جديد
          </button>
        </div>

        {/* Auth Form */}
        <form onSubmit={(e) => void handleSubmit(e)} className="mt-5 space-y-4" noValidate>
          {/* Username Input */}
          <div>
            <div className="mb-1.5 flex items-center justify-between gap-2">
              <label htmlFor="auth-username" className="text-xs font-semibold text-slate-700">
                اسم المستخدم
              </label>
              {inputUsername.trim() && normalizedPreview !== inputUsername.trim().toLowerCase() && (
                <span className="font-mono text-[11px] text-slate-500 tabular-nums" dir="ltr">
                  ID: {normalizedPreview || '—'}
                </span>
              )}
            </div>
            <div className="relative">
              <UserIcon className="pointer-events-none absolute right-3.5 top-1/2 h-4 w-4 -translate-y-1/2 text-slate-400" />
              <input
                id="auth-username"
                type="text"
                dir="ltr"
                autoComplete="username"
                value={inputUsername}
                onChange={(e) => {
                  setInputUsername(e.target.value);
                  if (localError) setLocalError(null);
                  if (authError) onClearError();
                }}
                placeholder="eslam_99"
                className="min-h-[42px] w-full rounded-xl border border-slate-300 bg-slate-50/50 pr-10 pl-3.5 text-sm text-slate-900 placeholder:text-slate-400 transition focus:border-[#2563EB] focus:bg-white focus:outline-none focus:ring-3 focus:ring-blue-500/15"
              />
            </div>
          </div>

          {/* Password Input */}
          <div>
            <div className="mb-1.5 flex items-center justify-between gap-2">
              <label htmlFor="auth-password" className="text-xs font-semibold text-slate-700">
                كلمة المرور
              </label>
              {mode === 'register' && (
                <span className={`text-[11px] font-medium ${strength.textClass}`}>
                  {strength.label}
                </span>
              )}
            </div>
            <div className="relative">
              <Lock className="pointer-events-none absolute right-3.5 top-1/2 h-4 w-4 -translate-y-1/2 text-slate-400" />
              <input
                id="auth-password"
                type={showPassword ? 'text' : 'password'}
                dir="ltr"
                autoComplete={mode === 'login' ? 'current-password' : 'new-password'}
                value={password}
                onChange={(e) => {
                  setPassword(e.target.value);
                  if (localError) setLocalError(null);
                  if (authError) onClearError();
                }}
                placeholder="••••••••"
                className="min-h-[42px] w-full rounded-xl border border-slate-300 bg-slate-50/50 pr-10 pl-11 text-sm text-slate-900 placeholder:text-slate-400 transition focus:border-[#2563EB] focus:bg-white focus:outline-none focus:ring-3 focus:ring-blue-500/15"
              />
              <button
                type="button"
                onClick={() => setShowPassword((v) => !v)}
                aria-label={showPassword ? 'إخفاء كلمة المرور' : 'إظهار كلمة المرور'}
                className="absolute left-1.5 top-1/2 flex h-8 w-8 -translate-y-1/2 items-center justify-center rounded-lg text-slate-400 transition hover:bg-slate-100 hover:text-slate-700"
              >
                {showPassword ? <EyeOff className="h-4 w-4" /> : <Eye className="h-4 w-4" />}
              </button>
            </div>

            {mode === 'register' && (
              <div className="mt-2 grid grid-cols-3 gap-1.5" aria-hidden="true">
                {[1, 2, 3].map((step) => (
                  <span
                    key={step}
                    className={`h-1 rounded-full transition-colors duration-150 ${
                      strength.level >= step ? strength.barClass : 'bg-slate-200'
                    }`}
                  />
                ))}
              </div>
            )}
          </div>

          {/* Confirm Password (Registration only) */}
          {mode === 'register' && (
            <div>
              <label htmlFor="auth-password-confirm" className="mb-1.5 block text-xs font-semibold text-slate-700">
                تأكيد كلمة المرور
              </label>
              <div className="relative">
                <Lock className="pointer-events-none absolute right-3.5 top-1/2 h-4 w-4 -translate-y-1/2 text-slate-400" />
                <input
                  id="auth-password-confirm"
                  type={showConfirm ? 'text' : 'password'}
                  dir="ltr"
                  autoComplete="new-password"
                  value={confirmPassword}
                  onChange={(e) => {
                    setConfirmPassword(e.target.value);
                    if (localError) setLocalError(null);
                  }}
                  placeholder="••••••••"
                  className="min-h-[42px] w-full rounded-xl border border-slate-300 bg-slate-50/50 pr-10 pl-11 text-sm text-slate-900 placeholder:text-slate-400 transition focus:border-[#2563EB] focus:bg-white focus:outline-none focus:ring-3 focus:ring-blue-500/15"
                />
                <button
                  type="button"
                  onClick={() => setShowConfirm((v) => !v)}
                  aria-label={showConfirm ? 'إخفاء تأكيد كلمة المرور' : 'إظهار تأكيد كلمة المرور'}
                  className="absolute left-1.5 top-1/2 flex h-8 w-8 -translate-y-1/2 items-center justify-center rounded-lg text-slate-400 transition hover:bg-slate-100 hover:text-slate-700"
                >
                  {showConfirm ? <EyeOff className="h-4 w-4" /> : <Eye className="h-4 w-4" />}
                </button>
              </div>
            </div>
          )}

          {/* Confirm Name, Phone Number & Optional UI-only Verification Code (Registration only) */}
          {mode === 'register' && (
            <>
              <div>
                <label htmlFor="auth-confirm-name" className="mb-1.5 block text-xs font-semibold text-slate-700">
                  تأكيد الاسم
                </label>
                <div className="relative">
                  <UserIcon className="pointer-events-none absolute right-3.5 top-1/2 h-4 w-4 -translate-y-1/2 text-slate-400" />
                  <input
                    id="auth-confirm-name"
                    type="text"
                    autoComplete="name"
                    required
                    value={confirmName}
                    onChange={(e) => {
                      setConfirmName(e.target.value);
                      if (localError) setLocalError(null);
                      if (authError) onClearError();
                    }}
                    placeholder="اكتب الاسم للتأكيد"
                    className="min-h-[42px] w-full rounded-xl border border-slate-300 bg-slate-50/50 pr-10 pl-3.5 text-sm text-slate-900 placeholder:text-slate-400 transition focus:border-[#2563EB] focus:bg-white focus:outline-none focus:ring-3 focus:ring-blue-500/15"
                  />
                </div>
              </div>
              <div>
                <label htmlFor="auth-phone" className="mb-1.5 block text-xs font-semibold text-slate-700">
                  رقم الهاتف
                </label>
                <div className="relative">
                  <Phone className="pointer-events-none absolute right-3.5 top-1/2 h-4 w-4 -translate-y-1/2 text-slate-400" />
                  <input
                    id="auth-phone"
                    type="tel"
                    dir="ltr"
                    autoComplete="tel"
                    value={phoneNumber}
                    onChange={(e) => {
                      setPhoneNumber(e.target.value);
                      if (localError) setLocalError(null);
                      if (authError) onClearError();
                    }}
                    placeholder="+966 5X XXX XXXX"
                    className="min-h-[42px] w-full rounded-xl border border-slate-300 bg-slate-50/50 pr-10 pl-3.5 text-sm text-slate-900 placeholder:text-slate-400 transition focus:border-[#2563EB] focus:bg-white focus:outline-none focus:ring-3 focus:ring-blue-500/15"
                  />
                </div>
              </div>
              <div>
                <label htmlFor="auth-phone-code" className="mb-1.5 block text-xs font-semibold text-slate-700">
                  الكود التابع للرقم <span className="font-normal text-slate-400">(اختياري)</span>
                </label>
                <div className="relative">
                  <Hash className="pointer-events-none absolute right-3.5 top-1/2 h-4 w-4 -translate-y-1/2 text-slate-400" />
                  <input
                    id="auth-phone-code"
                    type="text"
                    inputMode="numeric"
                    dir="ltr"
                    value={phoneCode}
                    onChange={(e) => setPhoneCode(e.target.value)}
                    placeholder="1234"
                    className="min-h-[42px] w-full rounded-xl border border-slate-300 bg-slate-50/50 pr-10 pl-3.5 text-sm text-slate-900 placeholder:text-slate-400 transition focus:border-[#2563EB] focus:bg-white focus:outline-none focus:ring-3 focus:ring-blue-500/15"
                  />
                </div>
              </div>
            </>
          )}

          {/* Inline Error Alert */}
          {displayError && (
            <div
              role="alert"
              className="flex items-start gap-2 rounded-xl border border-red-200 bg-red-50 px-3.5 py-2.5 text-xs leading-relaxed text-red-700"
            >
              <AlertCircle className="mt-0.5 h-4 w-4 shrink-0 text-red-600" />
              <span>{displayError}</span>
            </div>
          )}

          {/* Primary Submit Action */}
          <button
            type="submit"
            disabled={authBusy}
            className="flex min-h-[44px] w-full items-center justify-center gap-2 rounded-xl bg-[#2563EB] px-4 py-2.5 text-sm font-semibold text-white transition duration-150 hover:bg-blue-700 focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-[#2563EB] disabled:opacity-55 whitespace-nowrap"
          >
            {authBusy ? (
              <>
                <Loader2 className="h-4 w-4 animate-spin" />
                <span>{mode === 'login' ? 'جارٍ تسجيل الدخول...' : 'جارٍ إنشاء الحساب...'}</span>
              </>
            ) : (
              <>
                <span>{mode === 'login' ? 'تسجيل الدخول إلى الحساب' : 'إنشاء الحساب والبدء'}</span>
                <ArrowLeft className="h-4 w-4" />
              </>
            )}
          </button>
        </form>
      </div>

      {/* Hairline Divider & Google Sign-In */}
      <div className="mt-5">
        <div className="relative flex items-center py-1">
          <div className="grow border-t border-slate-200" />
          <span className="mx-3 shrink-0 text-[11px] font-medium text-slate-400">أو المتابعة عبر</span>
          <div className="grow border-t border-slate-200" />
        </div>

        <button
          type="button"
          disabled={authBusy}
          onClick={() => {
            setLocalError(null);
            onClearError();
            void onGoogleLogin();
          }}
          className="mt-3 flex min-h-[42px] w-full items-center justify-center gap-2.5 rounded-xl border border-slate-300 bg-white px-4 py-2 text-xs font-semibold text-slate-800 transition duration-150 hover:border-slate-400 hover:bg-slate-50 focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-slate-400 disabled:opacity-55 whitespace-nowrap"
        >
          <GoogleMark />
          <span>المتابعة باستخدام Google</span>
        </button>
      </div>
    </div>
  );
};
