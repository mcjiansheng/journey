import React, { useEffect, useMemo, useRef, useState, useId } from 'react';
import {
  Compass,
  Plus,
  LogIn,
  ArrowRight,
  UserRound,
  ScanLine,
  Link,
  CameraOff,
  CalendarDays,
  MapPin,
  ChevronRight,
} from 'lucide-react';
import { Modal, Field, AsyncButton, IconButton, Empty, errorMessage, useDraft } from './ui.jsx';
import { dateAdd, dateRangeDays } from '../domain.js';
import { resolveDestinationTimezone } from '../amap.js';
import {
  knownDestinationTimezone,
  knownTripTimezone,
  migrateTimezoneChoice,
  validTimezone,
  timezoneLabel,
} from '../destination-timezone.js';
import { MAX_CITIES, splitDestinations, tooManyDestinations } from '../destinations.js';
import TeamModePicker from './TeamModePicker.jsx';
import './entry.css';
export { default as Login } from './Login.jsx';
export function CreateTrip({ journey: j, onClose }) {
  const localZone = Intl.DateTimeFormat().resolvedOptions().timeZone;
  const [draft, setDraft] = useDraft(j, 'createTrip', {
    name: '',
    teamMode: 'admin',
    destination: '',
    startDate: '',
    endDate: '',
    currency: 'CNY',
    timezoneChoice: 'destination',
  });
  const [error, setError] = useState(''),
    [busy, setBusy] = useState(false),
    [extraOpen, setExtraOpen] = useState(false),
    [nameTouched, setNameTouched] = useState(false),
    [destinationTouched, setDestinationTouched] = useState(false);
  const nameInput = useRef(null),
    destinationInput = useRef(null);
  const [lookup, setLookup] = useState({
    destination: '',
    status: 'idle',
    timezone: null,
    error: '',
  });
  const lookupSequence = useRef(0);
  const extraId = useId();
  const form = {
    ...draft,
    teamMode: draft.teamMode || 'admin',
    endDate:
      draft.endDate ??
      (draft.startDate && Number(draft.dayCount) > 0
        ? dateAdd(draft.startDate, Number(draft.dayCount) - 1)
        : ''),
    timezoneChoice: migrateTimezoneChoice(draft),
  };
  const destination = form.destination.trim(),
    automatic = form.timezoneChoice === 'destination';
  const cities = splitDestinations(destination);
  const destinationTimezone =
    knownTripTimezone(destination) ||
    (lookup.destination === destination && lookup.status === 'ready' ? lookup.timezone : null);
  const timezone = automatic ? destinationTimezone || localZone : form.timezoneChoice;
  const reference = useMemo(
    () => (form.startDate ? new Date(`${form.startDate}T12:00:00Z`) : new Date()),
    [form.startDate],
  );
  const zones = useMemo(
    () => [
      ...new Set([
        localZone,
        'Asia/Shanghai',
        'Asia/Taipei',
        'Asia/Hong_Kong',
        'Asia/Macau',
        'UTC',
        ...Intl.supportedValuesOf('timeZone'),
      ]),
    ],
    [localZone],
  );
  const zoneOptions = useMemo(
    () =>
      zones.map((zone) => ({
        value: zone,
        label: `${timezoneLabel(zone, reference)} · ${zone.split('/').at(-1).replaceAll('_', ' ')}`,
      })),
    [zones, reference],
  );
  const update = (key, value) => {
    setDraft({ ...form, [key]: value });
    setError('');
  };
  useEffect(() => {
    const sequence = ++lookupSequence.current,
      controller = new AbortController();
    if (!automatic || knownTripTimezone(destination)) return () => controller.abort();
    if (!destination) {
      setLookup({ destination: '', status: 'idle', timezone: null, error: '' });
      return () => controller.abort();
    }
    if (lookup.destination === destination && lookup.status === 'ready')
      return () => controller.abort();
    setLookup({ destination, status: 'pending', timezone: null, error: '' });
    const timer = setTimeout(async () => {
      try {
        const zone = await resolveDestinationTimezone(destination, { signal: controller.signal });
        if (!controller.signal.aborted && sequence === lookupSequence.current)
          setLookup({ destination, status: 'ready', timezone: zone, error: '' });
      } catch (error) {
        if (!controller.signal.aborted && sequence === lookupSequence.current) {
          setLookup({ destination, status: 'error', timezone: null, error: '' });
        }
      }
    }, 400);
    return () => {
      clearTimeout(timer);
      controller.abort();
    };
  }, [destination, automatic]);
  const automaticLabel = destinationTimezone
    ? `目的地当地 · ${timezoneLabel(destinationTimezone, reference)}`
    : `当地时区 · ${timezoneLabel(localZone, reference)}`;
  const nameError = nameTouched && !form.name.trim() ? '请填写旅程名称（不能仅为空格）' : '';
  const destinationError = tooManyDestinations(destination)
    ? `最多填写 ${MAX_CITIES} 个城市`
    : destinationTouched && !destination
      ? '请填写目的地城市或地区（例如南京）'
      : '';
  const timezoneHelp =
    automatic && !destinationTimezone
      ? `时区：${timezoneLabel(timezone, reference)}，可在旅程管理中修改。`
      : automatic && cities.length > 1 && !knownDestinationTimezone(destination)
        ? `时区按第一站${cities[0]}：${timezoneLabel(timezone, reference)}`
        : timezoneLabel(timezone, reference);
  return (
    <Modal title="开始一段新旅程" initialFocus="input" onClose={onClose}>
      <form
        onSubmit={async (e) => {
          e.preventDefault();
          setError('');
          setNameTouched(true);
          setDestinationTouched(true);
          try {
            if (!form.name.trim()) {
              nameInput.current?.focus();
              return;
            }
            if (!destination || tooManyDestinations(destination)) {
              destinationInput.current?.focus();
              return;
            }
            const dayCount = dateRangeDays(form.startDate, form.endDate);
            if (!validTimezone(timezone)) {
              setExtraOpen(true);
              throw new Error('请选择旅程时区。');
            }
            setBusy(true);
            await j.createTrip({
              name: form.name.trim(),
              teamMode: form.teamMode,
              destination,
              startDate: form.startDate,
              dayCount,
              currency: form.currency,
              timezone,
            });
            localStorage.removeItem(`journey.form:${j.user?.id || 'guest'}:createTrip`);
            onClose();
          } catch (e) {
            setError(errorMessage(e));
          } finally {
            setBusy(false);
          }
        }}
      >
        <Field label="旅程名称" error={nameError}>
          <input
            ref={nameInput}
            required
            maxLength={120}
            value={form.name}
            autoFocus
            onChange={(e) => update('name', e.target.value)}
            onBlur={() => {
              if (form.name) setNameTouched(true);
            }}
            placeholder="给这次旅行起个名字"
          />
        </Field>
        <Field
          label="目的地"
          error={destinationError}
          help={cities.length > 1 ? `${cities.length} 个城市 · ${timezoneHelp}` : timezoneHelp}
        >
          <input
            ref={destinationInput}
            required
            maxLength={240}
            value={form.destination}
            onChange={(e) => update('destination', e.target.value)}
            onBlur={() => {
              if (form.destination) setDestinationTouched(true);
            }}
            placeholder="例如南京，多个城市用顿号分隔"
          />
        </Field>
        <div className="form-grid create-trip-dates">
          <Field label="出发日期" help="按目的地当地日期安排">
            <input
              type="date"
              required
              value={form.startDate}
              onChange={(e) => update('startDate', e.target.value)}
            />
          </Field>
          <Field label="结束日期">
            <input
              type="date"
              required
              min={form.startDate || undefined}
              max={form.startDate ? dateAdd(form.startDate, 364) : undefined}
              value={form.endDate}
              onChange={(e) => update('endDate', e.target.value)}
            />
          </Field>
        </div>
        <TeamModePicker
          value={form.teamMode}
          onChange={(mode) => update('teamMode', mode)}
          disabled={busy}
        />
        <div className="trip-extra-settings">
          <button
            type="button"
            className="trip-extra-toggle"
            aria-expanded={extraOpen}
            aria-controls={extraId}
            onClick={() => setExtraOpen((open) => !open)}
          >
            <ChevronRight size={15} aria-hidden="true" />
            更多设置
          </button>
          <div
            id={extraId}
            className="trip-extra-content"
            data-open={extraOpen}
            inert={!extraOpen}
            aria-hidden={!extraOpen}
          >
            <div className="trip-extra-inner">
              <Field
                label="旅程时区"
                error={
                  automatic && lookup.destination === destination && lookup.status === 'error'
                    ? lookup.error
                    : undefined
                }
              >
                <select
                  value={form.timezoneChoice}
                  onChange={(e) => update('timezoneChoice', e.target.value)}
                >
                  <option value="destination">{automaticLabel}</option>
                  {zoneOptions.map((zone) => (
                    <option value={zone.value} key={zone.value}>
                      {zone.label}
                    </option>
                  ))}
                </select>
              </Field>
              <Field label="记账币种">
                <select value={form.currency} onChange={(e) => update('currency', e.target.value)}>
                  {['CNY', 'USD', 'EUR', 'JPY', 'GBP', 'HKD', 'KRW', 'SGD', 'THB'].map((c) => (
                    <option key={c}>{c}</option>
                  ))}
                </select>
              </Field>
            </div>
          </div>
        </div>
        {error && (
          <p className="field-error" role="alert">
            {error}
          </p>
        )}
        <button className="primary full" disabled={busy} type="submit">
          {busy ? '正在创建…' : '创建旅程'}
          <ArrowRight size={17} />
        </button>
      </form>
    </Modal>
  );
}
export function inviteCode(input) {
  const text = input.trim();
  try {
    const u = new URL(text);
    return u.searchParams.get('invite') || u.pathname.split('/').filter(Boolean).at(-1);
  } catch {
    return text;
  }
}
export function JoinTrip({ journey: j, onClose, initialCode = '' }) {
  const [code, setCode] = useState(initialCode),
    [preview, setPreview] = useState(null),
    [error, setError] = useState(''),
    [scan, setScan] = useState(false);
  const video = useRef(null);
  // iOS Safari, Firefox and most in-app browsers lack BarcodeDetector (MOB-015).
  const canScan =
    typeof window !== 'undefined' &&
    'BarcodeDetector' in window &&
    !!navigator.mediaDevices?.getUserMedia;
  useEffect(() => {
    if (!scan) return;
    let stream,
      raf,
      cancelled = false;
    async function start() {
      try {
        if (!window.BarcodeDetector)
          throw new Error('此浏览器暂不支持扫码，请输入邀请编码或粘贴邀请链接。');
        stream = await navigator.mediaDevices.getUserMedia({
          video: { facingMode: 'environment' },
        });
        if (cancelled) {
          stream.getTracks().forEach((t) => t.stop());
          return;
        }
        video.current.srcObject = stream;
        await video.current.play();
        const detector = new BarcodeDetector({ formats: ['qr_code'] });
        async function tick() {
          if (cancelled) return;
          try {
            const codes = await detector.detect(video.current);
            if (codes.length) {
              setCode(inviteCode(codes[0].rawValue));
              setPreview(null);
              setScan(false);
              return;
            }
          } catch {}
          raf = requestAnimationFrame(tick);
        }
        tick();
      } catch (e) {
        setError(errorMessage(e));
        setScan(false);
      }
    }
    start();
    return () => {
      cancelled = true;
      cancelAnimationFrame(raf);
      stream?.getTracks().forEach((t) => t.stop());
    };
  }, [scan]);
  return (
    <Modal title="加入同伴的旅程" initialFocus="input" onClose={onClose}>
      <p className="muted">输入同伴发来的邀请编码，或粘贴邀请链接。</p>
      <Field label="邀请编码或链接">
        <input
          value={code}
          onChange={(e) => {
            setCode(e.target.value);
            setPreview(null);
          }}
          autoFocus
          autoComplete="off"
        />
      </Field>
      {canScan ? (
        <button
          className="secondary full"
          onClick={() => {
            setError('');
            setScan(!scan);
          }}
        >
          <ScanLine size={18} />
          {scan ? '停止扫码' : '扫描二维码'}
        </button>
      ) : (
        <p className="muted scan-unsupported">
          <ScanLine size={16} />
          这个浏览器不能直接扫码。可以用系统相机扫描二维码并打开链接，或把链接粘贴到上面。
        </p>
      )}
      {scan && <video className="scanner" ref={video} playsInline muted />}
      {preview && (
        <div className="invite-preview">
          <Compass size={26} />
          <h3>{preview.name}</h3>
          <p>{preview.teamMode === 'admin' ? '管理员团队' : '平等团队'} · 加入后可共同添加和编辑</p>
        </div>
      )}
      {error && (
        <p role="alert" className="field-error">
          {error}
        </p>
      )}
      <AsyncButton
        className="primary full"
        disabled={!code.trim()}
        onClick={async () => {
          setError('');
          try {
            const parsed = inviteCode(code);
            if (!j.user) {
              localStorage.setItem('journey.inviteIntent', parsed);
              onClose();
              return;
            }
            if (!preview) setPreview(await j.api(`/api/invites/${encodeURIComponent(parsed)}`));
            else {
              await j.joinTrip(parsed);
              localStorage.removeItem('journey.inviteIntent');
              onClose();
            }
          } catch (e) {
            setError(errorMessage(e));
          }
        }}
      >
        {!j.user ? '登录后继续' : preview ? '确认加入' : '查看旅程'}
        <ArrowRight size={17} />
      </AsyncButton>
    </Modal>
  );
}
function TripMembers({ trip }) {
  return (
    trip.members?.length > 0 && (
      <span className="trip-card-members">
        <span className="avatar-stack" aria-hidden="true">
          {trip.members.slice(0, 3).map((m) => (
            <span className="avatar" key={m.userId}>
              {m.displayName.slice(0, 1)}
            </span>
          ))}
        </span>
        <span>{trip.members.length} 人同行</span>
      </span>
    )
  );
}
function tripSummary(trip) {
  const count = trip.dayCount || 1;
  if (!trip.startDate) return `${count} 天 · 日期未定`;
  const end = dateAdd(trip.startDate, count - 1);
  return `${trip.startDate.slice(5).replace('-', '/')}–${end.slice(5).replace('-', '/')} · ${count} 天`;
}
function tripStatus(trip) {
  if (trip.archived) return '已归档';
  if (!trip.startDate) return '待出发';
  const today = new Intl.DateTimeFormat('sv-SE', { timeZone: trip.timezone }).format(new Date());
  const remaining = Math.round((Date.parse(trip.startDate) - Date.parse(today)) / 86400000);
  return remaining > 0
    ? `${remaining} 天后出发`
    : today > dateAdd(trip.startDate, (trip.dayCount || 1) - 1)
      ? '已结束'
      : '进行中';
}
function destinationTone(trip) {
  return [...(trip.destination || trip.name)].reduce((sum, c) => sum + c.codePointAt(0), 0) % 5;
}
export function Home({ journey: j, onCreate, onJoin, onSettings, onSync }) {
  const allTrips = j.trips || [],
    trips = allTrips.filter((t) => t.state !== 'deleted'),
    deletedTrips = allTrips.filter((t) => t.state === 'deleted');
  const recent = trips.find((t) => t.id === j.lastTripId),
    others = trips.filter((t) => t.id !== recent?.id);
  const load = j.tripsLoadState || { status: 'loading', error: null, hasLoaded: false };
  const [opening, setOpening] = useState(null),
    [openError, setOpenError] = useState(null),
    [retryError, setRetryError] = useState('');
  const mounted = useRef(false);
  useEffect(() => {
    mounted.current = true;
    return () => {
      mounted.current = false;
    };
  }, []);
  async function open(id) {
    if (opening) return;
    setOpening(id);
    setOpenError(null);
    try {
      await j.openTrip(id);
    } catch (e) {
      if (mounted.current) setOpenError({ id, message: errorMessage(e) });
    } finally {
      if (mounted.current) setOpening(null);
    }
  }
  async function retry() {
    setRetryError('');
    try {
      await j.retry();
    } catch (e) {
      if (mounted.current) setRetryError(errorMessage(e));
    }
  }
  const failed = load.status === 'error';
  return (
    <div className="home">
      <header className="home-header">
        <a className="brand" href="#" onClick={(e) => e.preventDefault()}>
          <Compass />
          同行<span>JOURNEY</span>
        </a>
        <button className="profile-button" aria-label="我的设置" onClick={onSettings}>
          <span className="avatar">
            {j.user?.displayName?.slice(0, 1) || <UserRound size={18} />}
          </span>
          <span>{j.user?.displayName || '我的设置'}</span>
        </button>
      </header>
      <main id="main" className="home-main">
        <h1>我的旅程</h1>
        {load.status === 'loading' && (
          <p className="muted" role="status">
            {allTrips.length ? '正在更新旅程列表…' : '正在加载旅程…'}
          </p>
        )}
        {failed && (
          <div className="home-load-state" role="status">
            <p>
              {allTrips.length
                ? '暂时无法更新旅程列表，以下显示本机保留的旅程。'
                : '旅程列表加载失败。'}
            </p>
            <p className="muted">{load.error || '未能连接到服务器，请检查网络连接后重试。'}</p>
            <AsyncButton className="text-button" onClick={retry}>
              重新加载旅程
            </AsyncButton>
          </div>
        )}
        {!!j.pendingRecoveryGroups?.length && (
          <div className="home-load-state">
            <p>有 {j.pendingRecoveryGroups.length} 段旅程的修改需要处理。</p>
            <button className="text-button" onClick={onSync}>
              查看保存与同步
            </button>
          </div>
        )}
        {openError && (
          <div className="home-load-state" role="alert">
            <p>打开旅程失败：{openError.message}</p>
            <button className="text-button" disabled={!!opening} onClick={() => open(openError.id)}>
              重新打开旅程
            </button>
          </div>
        )}
        {retryError && (
          <p className="field-error" role="alert">
            {retryError}
          </p>
        )}
        {opening && (
          <p className="muted" role="status">
            正在打开旅程…
          </p>
        )}
        {recent && (
          <button className="continue-card" disabled={!!opening} onClick={() => open(recent.id)}>
            <div
              className={`trip-art destination-tone-${destinationTone(recent)}`}
              aria-hidden="true"
            >
              {(recent.destination || recent.name).slice(0, 1)}
            </div>
            <div className="continue-content">
              <span className="eyebrow">继续旅程</span>
              <h2>{recent.name}</h2>
              <p>{tripSummary(recent)}</p>
              <span className="trip-status">{tripStatus(recent)}</span>
              <TripMembers trip={recent} />
            </div>
            <span className="continue-arrow">
              <ArrowRight />
            </span>
          </button>
        )}
        <div className="home-actions">
          <button className={recent ? 'secondary' : 'primary'} onClick={onCreate}>
            <Plus size={18} />
            创建旅程
          </button>
          <button className="secondary" onClick={onJoin}>
            <LogIn size={18} />
            加入旅程
          </button>
        </div>
        {load.status === 'ready' && allTrips.length === 0 && (
          <Empty icon={Compass} title="还没有旅程">
            创建一段旅程，或加入同伴的旅程。
          </Empty>
        )}
        {others.length > 0 && (
          <section className="other-trips">
            <h2>{recent ? '其他旅程' : '全部旅程'}</h2>
            <div className="trip-grid">
              {others.map((t) => (
                <button
                  className="trip-card"
                  key={t.id}
                  disabled={!!opening}
                  onClick={() => open(t.id)}
                >
                  <span
                    className={`trip-card-icon destination-tone-${destinationTone(t)}`}
                    aria-hidden="true"
                  >
                    {(t.destination || t.name).slice(0, 1)}
                  </span>
                  <h3>{t.name}</h3>
                  <p>{tripSummary(t)}</p>
                  <span className="trip-status">{tripStatus(t)}</span>
                  <TripMembers trip={t} />
                  <ArrowRight size={17} />
                </button>
              ))}
            </div>
          </section>
        )}
        {deletedTrips.length > 0 && (
          <section className="other-trips deleted-trips">
            <h2>已删除旅程</h2>
            <div className="trip-grid">
              {deletedTrips.map((t) => (
                <button
                  className="trip-card recovery-trip-card"
                  key={t.id}
                  disabled={!!opening}
                  onClick={() => open(t.id)}
                >
                  <h3>{t.name}</h3>
                  <p>
                    查看与恢复
                    {t.expressions?.some((e) => e.wishRestore)
                      ? ` · ${t.expressions.filter((e) => e.wishRestore).length} 位同伴希望恢复`
                      : ''}
                  </p>
                  <ArrowRight size={17} />
                </button>
              ))}
            </div>
          </section>
        )}
      </main>
    </div>
  );
}
