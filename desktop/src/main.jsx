import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { createRoot } from 'react-dom/client';
import {
  AudioLines, ArrowLeft, ArrowRight, Check, ChevronDown, CircleHelp,
  Clock3, Disc3, FolderOpen, Heart, Home, ListMusic, Maximize2,
  MoreHorizontal, Music2, Pause, Play, Plus, Repeat, Search, Settings2, Shuffle,
  SkipBack, SkipForward, SlidersHorizontal, Sparkles, Video, Volume2, VolumeX, X,
} from 'lucide-react';
import './style.css';

const STORAGE = { songs: 'tunify.desktop.songs.v1', favorites: 'tunify.desktop.favorites.v1', playlists: 'tunify.desktop.playlists.v1', volume: 'tunify.desktop.volume.v1' };
const readJson = (key, fallback) => {
  try { return JSON.parse(localStorage.getItem(key) || 'null') ?? fallback; } catch { return fallback; }
};
const formatTime = (seconds = 0) => {
  if (!Number.isFinite(seconds) || seconds < 0) return '0:00';
  const mins = Math.floor(seconds / 60);
  return `${mins}:${String(Math.floor(seconds % 60)).padStart(2, '0')}`;
};
const dedupe = (list) => [...new Map(list.map((song) => [song.id, song])).values()];

function App() {
  const [songs, setSongs] = useState(() => readJson(STORAGE.songs, []));
  const [favorites, setFavorites] = useState(() => readJson(STORAGE.favorites, []));
  const [playlists, setPlaylists] = useState(() => readJson(STORAGE.playlists, []));
  const [current, setCurrent] = useState(null);
  const [playing, setPlaying] = useState(false);
  const [activeTab, setActiveTab] = useState('home');
  const [activePlaylist, setActivePlaylist] = useState(null);
  const [query, setQuery] = useState('');
  const [duration, setDuration] = useState(0);
  const [position, setPosition] = useState(0);
  const [volume, setVolume] = useState(() => Number(localStorage.getItem(STORAGE.volume) ?? 0.82));
  const [muted, setMuted] = useState(false);
  const [shuffle, setShuffle] = useState(false);
  const [repeat, setRepeat] = useState(false);
  const [busy, setBusy] = useState(false);
  const [toast, setToast] = useState('');
  const [settingsOpen, setSettingsOpen] = useState(false);
  const audioRef = useRef(null);
  const videoRef = useRef(null);
  const filesRef = useRef(null);
  const folderRef = useRef(null);
  const searchRef = useRef(null);

  useEffect(() => localStorage.setItem(STORAGE.songs, JSON.stringify(songs.filter((song) => !song.src?.startsWith('blob:')))), [songs]);
  useEffect(() => localStorage.setItem(STORAGE.favorites, JSON.stringify(favorites)), [favorites]);
  useEffect(() => localStorage.setItem(STORAGE.playlists, JSON.stringify(playlists)), [playlists]);
  useEffect(() => { localStorage.setItem(STORAGE.volume, String(volume)); }, [volume]);
  useEffect(() => {
    if (!toast) return undefined;
    const timer = setTimeout(() => setToast(''), 3200);
    return () => clearTimeout(timer);
  }, [toast]);

  const addSongs = useCallback((incoming, startFirst = false) => {
    const fresh = dedupe(incoming || []);
    if (!fresh.length) return;
    setSongs((existing) => dedupe([...fresh, ...existing]));
    setToast(`اتضاف ${fresh.length} ملف${fresh.length === 1 ? '' : 'ات'} للمكتبة`);
    if (startFirst) setCurrent(fresh[0]);
  }, []);

  const chooseFiles = useCallback(async () => {
    if (window.tunifyDesktop) {
      const result = await window.tunifyDesktop.chooseFiles();
      addSongs(result, !current && result.length > 0);
    } else {
      filesRef.current?.click();
    }
  }, [addSongs, current]);

  const chooseFolder = useCallback(async () => {
    if (window.tunifyDesktop) {
      setBusy(true);
      try {
        const result = await window.tunifyDesktop.chooseFolder();
        addSongs(result, !current && result.length > 0);
      } catch { setToast('ماقدرناش نقرأ المجلد ده'); }
      finally { setBusy(false); }
    } else {
      folderRef.current?.click();
    }
  }, [addSongs, current]);

  useEffect(() => {
    if (!window.tunifyDesktop) return undefined;
    window.tunifyDesktop.getLaunchFiles().then((records) => addSongs(records, true));
    return window.tunifyDesktop.onLaunchFiles((records) => addSongs(records, true));
  }, [addSongs]);

  const sourceFor = (song) => song?.src || '';
  useEffect(() => {
    const element = current?.type === 'video' ? videoRef.current : audioRef.current;
    const other = current?.type === 'video' ? audioRef.current : videoRef.current;
    if (other) { other.pause(); other.removeAttribute('src'); other.load(); }
    if (!element || !current) { setPlaying(false); setPosition(0); setDuration(0); return; }
    element.src = sourceFor(current);
    element.volume = muted ? 0 : volume;
    element.load();
    setPosition(0);
    setDuration(0);
    const attempt = element.play();
    if (attempt?.then) attempt.then(() => setPlaying(true)).catch(() => setPlaying(false));
    return () => element.pause();
  }, [current?.id]);

  useEffect(() => {
    [audioRef.current, videoRef.current].forEach((element) => {
      if (element) element.volume = muted ? 0 : volume;
    });
  }, [volume, muted]);

  const libraryView = useMemo(() => {
    let list = songs;
    if (activeTab === 'videos') list = songs.filter((song) => song.type === 'video');
    if (activeTab === 'favorites') list = songs.filter((song) => favorites.includes(song.id));
    if (activeTab === 'playlist' && activePlaylist) list = songs.filter((song) => activePlaylist.trackIds.includes(song.id));
    if (query.trim()) {
      const needle = query.trim().toLocaleLowerCase();
      list = list.filter((song) => `${song.title} ${song.artist} ${song.album}`.toLocaleLowerCase().includes(needle));
    }
    return list;
  }, [activeTab, activePlaylist, favorites, query, songs]);

  const playSong = useCallback((song, list = libraryView) => {
    if (!song) return;
    const queue = list.length ? list : songs;
    const index = queue.findIndex((entry) => entry.id === song.id);
    setQueueIds(queue.map((entry) => entry.id));
    setQueueIndex(index);
    setSongs((items) => items.map((entry) => entry.id === song.id ? { ...entry, lastPlayedAt: Date.now(), playCount: (entry.playCount || 0) + 1 } : entry));
    if (current?.id === song.id) {
      const element = current.type === 'video' ? videoRef.current : audioRef.current;
      if (element) { element.currentTime = 0; element.play().then(() => setPlaying(true)).catch(() => {}); }
      return;
    }
    setCurrent(song);
  }, [current, libraryView, songs]);
  const [queueIds, setQueueIds] = useState([]);
  const [queueIndex, setQueueIndex] = useState(-1);

  const jumpToQueue = useCallback((direction) => {
    if (!queueIds.length) return;
    let nextIndex;
    if (shuffle && queueIds.length > 1) {
      do { nextIndex = Math.floor(Math.random() * queueIds.length); } while (nextIndex === queueIndex);
    } else {
      nextIndex = queueIndex + direction;
      if (repeat) nextIndex = (nextIndex + queueIds.length) % queueIds.length;
      else if (nextIndex < 0 || nextIndex >= queueIds.length) { setPlaying(false); return; }
    }
    const next = songs.find((song) => song.id === queueIds[nextIndex]);
    setQueueIndex(nextIndex);
    if (next) setCurrent(next);
  }, [queueIds, queueIndex, repeat, shuffle, songs]);

  const togglePlay = useCallback(() => {
    const element = current?.type === 'video' ? videoRef.current : audioRef.current;
    if (!current) {
      if (libraryView.length) playSong(libraryView[0], libraryView);
      else chooseFiles();
      return;
    }
    if (!element) return;
    if (element.paused) element.play().then(() => setPlaying(true)).catch(() => setToast('مش قادرين نشغل الملف ده'));
    else { element.pause(); setPlaying(false); }
  }, [chooseFiles, current, libraryView, playSong]);

  useEffect(() => {
    const handleKeys = (event) => {
      const tag = document.activeElement?.tagName;
      if (tag === 'INPUT' || tag === 'TEXTAREA') return;
      if (event.code === 'Space') { event.preventDefault(); togglePlay(); }
      if (event.key === 'ArrowRight') { const el = current?.type === 'video' ? videoRef.current : audioRef.current; if (el) el.currentTime += 10; }
      if (event.key === 'ArrowLeft') { const el = current?.type === 'video' ? videoRef.current : audioRef.current; if (el) el.currentTime = Math.max(0, el.currentTime - 10); }
      if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 'o') { event.preventDefault(); chooseFiles(); }
      if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 'k') { event.preventDefault(); searchRef.current?.focus(); }
    };
    window.addEventListener('keydown', handleKeys);
    return () => window.removeEventListener('keydown', handleKeys);
  }, [chooseFiles, current, togglePlay]);

  const toggleFavorite = (song) => setFavorites((existing) => existing.includes(song.id) ? existing.filter((id) => id !== song.id) : [...existing, song.id]);
  const createPlaylist = (initialSong = null) => {
    const name = window.prompt('اسم قائمة التشغيل الجديدة؟');
    if (!name?.trim()) return;
    const playlist = { id: crypto.randomUUID(), name: name.trim(), trackIds: initialSong ? [initialSong.id] : [] };
    setPlaylists((items) => [playlist, ...items]);
    setActivePlaylist(playlist);
    setActiveTab('playlist');
    setToast('اتعملت قائمة التشغيل');
  };
  const addToPlaylist = (song) => {
    if (!playlists.length) { createPlaylist(song); return; }
    const selection = window.prompt(`اكتب رقم القائمة لإضافة الملف:\n${playlists.map((item, index) => `${index + 1}. ${item.name}`).join('\n')}`);
    const index = Number(selection) - 1;
    if (!Number.isInteger(index) || !playlists[index]) return;
    setPlaylists((items) => items.map((item, itemIndex) => itemIndex === index ? { ...item, trackIds: [...new Set([...item.trackIds, song.id])] } : item));
    setToast('اتضاف الملف لقائمة التشغيل');
  };

  const onBrowserFiles = (event, folder = false) => {
    const selected = [...(event.target.files || [])];
    const records = selected.filter((file) => file.type.startsWith('audio/') || file.type.startsWith('video/') || /\.(mp3|m4a|aac|wav|flac|ogg|opus|wma|mp4|mkv|mov|avi|webm|wmv|mpeg|mpg|3gp)$/i.test(file.name)).map((file) => ({
      id: `${file.name}:${file.size}:${file.lastModified}`,
      title: file.name.replace(/\.[^.]+$/, ''),
      artist: folder ? 'من مجلد الجهاز' : 'من ملفات الجهاز',
      album: 'ملفات محلية',
      extension: file.name.split('.').pop()?.toUpperCase() || 'MEDIA',
      type: file.type.startsWith('video/') || /\.(mp4|mkv|mov|avi|webm|wmv|mpeg|mpg|3gp)$/i.test(file.name) ? 'video' : 'audio',
      src: URL.createObjectURL(file),
      size: file.size,
      addedAt: file.lastModified,
    }));
    addSongs(records, !current && records.length > 0);
    event.target.value = '';
  };

  const tabTitle = activeTab === 'videos' ? 'الفيديوهات' : activeTab === 'favorites' ? 'المفضّلة' : activeTab === 'playlist' ? activePlaylist?.name || 'قوائم التشغيل' : activeTab === 'library' ? 'مكتبتي' : 'مساحتك الموسيقية';
  const hour = new Date().getHours();
  const greeting = hour >= 5 && hour < 12 ? 'صباح الخير' : hour >= 12 && hour < 17 ? 'نهارك جميل' : 'مساء الخير';
  const recentlyPlayed = [...songs].filter((song) => song.playCount > 0).sort((a, b) => (b.lastPlayedAt || 0) - (a.lastPlayedAt || 0)).slice(0, 8);
  const quickPickSongs = dedupe([...songs.filter((song) => favorites.includes(song.id)), ...recentlyPlayed, ...songs]).slice(0, 6);
  return (
    <div className="app-shell">
      <aside className="sidebar">
        <div className="brand"><div className="brand-mark"><img src="/tunify_original_logo.png" alt="" /></div><div><strong>Tunify</strong><span>DESKTOP</span></div></div>
        <button className="import-cta" onClick={chooseFiles}><Plus size={17} /><span>إضافة ملفات</span><kbd>Ctrl O</kbd></button>
        <div className="nav-section-label">المكتبة</div>
        <nav className="main-nav">
          <NavItem icon={<Home />} label="الرئيسية" active={activeTab === 'home'} onClick={() => { setActiveTab('home'); setActivePlaylist(null); }} />
          <NavItem icon={<ListMusic />} label="كل الموسيقى" active={activeTab === 'library'} count={songs.length} onClick={() => { setActiveTab('library'); setActivePlaylist(null); }} />
          <NavItem icon={<Video />} label="الفيديوهات" active={activeTab === 'videos'} count={songs.filter((song) => song.type === 'video').length} onClick={() => { setActiveTab('videos'); setActivePlaylist(null); }} />
          <NavItem icon={<Heart />} label="المفضّلة" active={activeTab === 'favorites'} count={favorites.length} onClick={() => { setActiveTab('favorites'); setActivePlaylist(null); }} />
        </nav>
        <div className="nav-section-label playlist-heading"><span>قوائم التشغيل</span><button title="قائمة جديدة" onClick={() => createPlaylist()}><Plus size={16} /></button></div>
        <nav className="playlist-nav">
          {playlists.map((playlist) => <button key={playlist.id} className={`nav-item ${activeTab === 'playlist' && activePlaylist?.id === playlist.id ? 'active' : ''}`} onClick={() => { setActiveTab('playlist'); setActivePlaylist(playlist); }}><Disc3 size={17} /><span>{playlist.name}</span></button>)}
          {!playlists.length && <p className="empty-playlists">اعمل قائمة لأغانيك اللي بتحبها</p>}
        </nav>
        <div className="sidebar-bottom">
          <div className="library-summary"><div className="summary-icon"><Music2 size={17} /></div><div><b>{songs.length} ملف</b><span>{songs.filter((song) => song.type === 'video').length} فيديو · {songs.filter((song) => song.type !== 'video').length} صوت</span></div></div>
          <button className="settings-link" onClick={() => setSettingsOpen(true)}><Settings2 size={17} /> الإعدادات</button>
          <div className="desktop-badge"><span className="online-dot" /> ملفاتك بتفضل على جهازك</div>
        </div>
      </aside>

      <main className="main-area">
        <header className="topbar">
          <div className="history-buttons"><button aria-label="رجوع" onClick={() => history.back()}><ArrowRight size={17} /></button><button aria-label="تقدم" onClick={() => history.forward()}><ArrowLeft size={17} /></button></div>
          <label className="search-box"><Search size={17} /><input ref={searchRef} value={query} onChange={(event) => setQuery(event.target.value)} placeholder="دور على أغنية، فنان أو فيديو..." /><kbd>Ctrl K</kbd></label>
          <div className="top-actions"><span className="desktop-label"><span className="green-pulse" /> نسخة الكمبيوتر</span><button className="icon-button" onClick={() => setSettingsOpen(true)} aria-label="الإعدادات"><Settings2 size={18} /></button><button className="profile-chip"><span className="profile-avatar">T</span><span>مكتبتي</span><ChevronDown size={14} /></button></div>
        </header>

        <div className="content-scroll">
          {activeTab === 'home' ? (
            <>
              <section className="phone-home-header">
                <div className="greeting-block"><div className="greeting-avatar">{current?.title?.charAt(0)?.toUpperCase() || 'T'}</div><div><span className="greeting-label">{greeting}</span><h1>موسيقاك، على ذوقك</h1><p>اختار حاجة تكمل يومك</p></div></div>
                <img className="home-tunify-logo" src="/tunify_original_logo.png" alt="Tunify" width="42" height="42" />
              </section>
              <div className="home-filter-pills">
                <button className="home-filter active" onClick={() => { setActiveTab('home'); setQuery(''); }}><Music2 size={15} /> الكل</button>
                <button className="home-filter" onClick={() => setActiveTab('favorites')}><Heart size={15} /> المفضّلة <span>{favorites.length}</span></button>
                <button className="home-filter" onClick={() => setActiveTab('videos')}><Video size={15} /> الفيديوهات</button>
                <button className="home-filter" onClick={chooseFiles}><Plus size={15} /> إضافة ملفات</button>
              </div>
              {quickPickSongs.length > 0 && <section className="section-block phone-quick-section"><div className="section-heading"><div><span className="section-kicker">مكتبتك</span><h2>اختيارات سريعة</h2></div><button className="text-button" onClick={() => setActiveTab('library')}>عرض الكل <ArrowLeft size={15} /></button></div><div className="phone-quick-grid">{quickPickSongs.map((song) => <button key={song.id} className={`phone-quick-card ${current?.id === song.id ? 'selected' : ''}`} onClick={() => playSong(song, quickPickSongs)}><span className={`phone-cover ${song.type === 'video' ? 'video' : ''}`}>{song.type === 'video' ? <Video size={18} /> : <Music2 size={18} />}</span><span className="phone-quick-title">{song.title}</span>{current?.id === song.id ? <AudioLines className="quick-playing" size={16} /> : null}</button>)}</div></section>}
              {recentlyPlayed.length > 0 && <section className="section-block phone-recent-section"><div className="section-heading"><div><span className="section-kicker">كمّل من حيث توقفت</span><h2>اتشغلت مؤخراً</h2></div><button className="text-button" onClick={() => setActiveTab('library')}>عرض الكل <ArrowLeft size={15} /></button></div><div className="phone-recent-grid">{recentlyPlayed.slice(0, 6).map((song, index) => <button key={song.id} className="phone-recent-card" onClick={() => playSong(song, recentlyPlayed)}><span className={`recent-art art-${index % 4}`}>{song.type === 'video' ? <Video size={28} /> : <Music2 size={28} />}<span className="recent-play"><Play size={15} fill="currentColor" /></span></span><b>{song.title}</b><small>{song.artist}</small></button>)}</div></section>}
              <section className="section-block"><div className="section-heading"><div><span className="section-kicker">مكتبتك</span><h2>اتضافت مؤخراً</h2></div><button className="text-button" onClick={() => setActiveTab('library')}>عرض الكل <ArrowLeft size={15} /></button></div>
                {libraryView.length ? <TrackList songs={libraryView.slice(0, 6)} current={current} playing={playing} favorites={favorites} onPlay={(song) => playSong(song, libraryView)} onFavorite={toggleFavorite} onAddToPlaylist={addToPlaylist} onMore={() => setToast('استخدم علامة + لإضافة الملف لقائمة تشغيل')} /> : <EmptyState onAdd={chooseFiles} onFolder={chooseFolder} busy={busy} search={query} />}
              </section>
            </>
          ) : (
            <>
              <section className="page-heading"><div className="page-heading-icon">{activeTab === 'videos' ? <Video size={21} /> : activeTab === 'favorites' ? <Heart size={21} /> : activeTab === 'playlist' ? <Disc3 size={21} /> : <AudioLines size={21} />}</div><div><div className="section-kicker">مساحتك الموسيقية</div><h1>{tabTitle}</h1><p>{libraryView.length} ملف {query ? 'مطابق لبحثك' : 'متاح للتشغيل'}</p></div><button className="primary-button compact" onClick={activeTab === 'videos' ? chooseFiles : chooseFolder}><FolderOpen size={16} /> {activeTab === 'videos' ? 'إضافة فيديو' : 'إضافة مجلد'}</button></section>
              {activeTab === 'playlist' && activePlaylist && <div className="playlist-toolbar"><span>{activePlaylist.trackIds.length} ملف في القائمة</span><button className="outline-button small" onClick={() => setPlaylists((items) => items.filter((item) => item.id !== activePlaylist.id))}>حذف القائمة</button></div>}
              {libraryView.length ? <TrackList songs={libraryView} current={current} playing={playing} favorites={favorites} onPlay={(song) => playSong(song, libraryView)} onFavorite={toggleFavorite} onAddToPlaylist={addToPlaylist} onMore={() => setToast('المزيد من خيارات الملف قريباً')} /> : <EmptyState onAdd={chooseFiles} onFolder={chooseFolder} busy={busy} search={query} />}
            </>
          )}
        </div>

        <footer className="player-bar">
          <div className="now-playing">
            {current ? <div className={`mini-cover ${current.type === 'video' ? 'video-cover' : ''}`}>{current.type === 'video' ? <Video size={20} /> : <AudioLines size={20} />}</div> : <div className="mini-cover empty-cover"><Music2 size={20} /> </div>}
            <div className="now-meta"><b>{current?.title || 'اختار حاجة تشغلها'}</b><span>{current?.artist || 'المشغّل جاهز'}</span></div>
            {current && <button className={`heart-button ${favorites.includes(current.id) ? 'liked' : ''}`} aria-label="إضافة للمفضّلة" onClick={() => toggleFavorite(current)}><Heart size={17} fill={favorites.includes(current.id) ? 'currentColor' : 'none'} /></button>}
          </div>
          <div className="transport"><div className="transport-buttons"><button className={`transport-minor ${shuffle ? 'is-on' : ''}`} onClick={() => setShuffle(!shuffle)} title="تشغيل عشوائي"><Shuffle size={16} /></button><button className="transport-minor" onClick={() => jumpToQueue(-1)} aria-label="السابق"><SkipForward size={18} /></button><button className="play-button" onClick={togglePlay} aria-label={playing ? 'إيقاف' : 'تشغيل'}>{playing ? <Pause size={19} fill="currentColor" /> : <Play size={19} fill="currentColor" />}</button><button className="transport-minor" onClick={() => jumpToQueue(1)} aria-label="التالي"><SkipBack size={18} /></button><button className={`transport-minor ${repeat ? 'is-on' : ''}`} onClick={() => setRepeat(!repeat)} title="تكرار"><Repeat size={16} /></button></div><div className="seek-row"><span>{formatTime(position)}</span><input className="seek-slider" type="range" min="0" max={Math.max(duration, 1)} step="0.1" value={Math.min(position, duration || 0)} onChange={(event) => { const el = current?.type === 'video' ? videoRef.current : audioRef.current; if (el) el.currentTime = Number(event.target.value); }} /><span>{formatTime(duration)}</span></div></div>
          <div className="player-tools"><button className="volume-toggle" onClick={() => setMuted(!muted)} aria-label="كتم الصوت">{muted || volume === 0 ? <VolumeX size={17} /> : <Volume2 size={17} />}</button><input className="volume-slider" aria-label="مستوى الصوت" type="range" min="0" max="1" step="0.01" value={muted ? 0 : volume} onChange={(event) => { setMuted(false); setVolume(Number(event.target.value)); }} /><button className="icon-button queue-button" onClick={() => setSettingsOpen(true)} title="معلومات"><MoreHorizontal size={19} /></button></div>
        </footer>
      </main>

      <aside className="now-panel">
        <div className="panel-head"><span>يُشغّل الآن</span><div className="panel-head-actions">{current?.type === 'video' && <button className="icon-button" title="ملء الشاشة" onClick={() => videoRef.current?.requestFullscreen?.()}><Maximize2 size={16} /></button>}<button className="icon-button" onClick={() => setSettingsOpen(true)}><MoreHorizontal size={18} /></button></div></div>
        {current?.type === 'video' ? <div className="video-stage"><video ref={videoRef} playsInline onTimeUpdate={(event) => setPosition(event.currentTarget.currentTime)} onLoadedMetadata={(event) => setDuration(event.currentTarget.duration || 0)} onPlay={() => setPlaying(true)} onPause={() => setPlaying(false)} onEnded={() => jumpToQueue(1)} /><div className="video-watermark"><Video size={14} /> فيديو</div></div> : <div className={`large-art ${current ? 'has-track' : ''}`}><div className="large-art-glow" /><div className="large-art-disc"><AudioLines size={68} strokeWidth={1.2} /></div><span className="art-caption">TUNIFY · DESKTOP</span></div>}
        <div className="panel-track"><div className="panel-track-copy"><b>{current?.title || 'مفيش حاجة شغالة'}</b><span>{current?.artist || 'ابدأ بإضافة الموسيقى من جهازك'}</span></div>{current && <button className={`heart-button ${favorites.includes(current.id) ? 'liked' : ''}`} onClick={() => toggleFavorite(current)}><Heart size={18} fill={favorites.includes(current.id) ? 'currentColor' : 'none'} /></button>}</div>
        <div className="panel-album"><span>تفاصيل الملف</span><div className="detail-row"><span>النوع</span><b>{current?.type === 'video' ? 'فيديو' : current ? 'صوت' : '—'}</b></div><div className="detail-row"><span>الصيغة</span><b>{current?.extension || '—'}</b></div><div className="detail-row"><span>المجلد</span><b className="folder-value">{current?.album || '—'}</b></div></div>
        <div className="panel-tip"><Sparkles size={16} /><span>اختصار مفيد: اضغط <kbd>Space</kbd> للتشغيل والإيقاف، واستخدم الأسهم للتنقل ١٠ ثواني.</span></div>
      </aside>

      <audio ref={audioRef} onTimeUpdate={(event) => setPosition(event.currentTarget.currentTime)} onLoadedMetadata={(event) => setDuration(event.currentTarget.duration || 0)} onPlay={() => setPlaying(true)} onPause={() => setPlaying(false)} onEnded={() => jumpToQueue(1)} />
      <input ref={filesRef} className="hidden-input" type="file" multiple accept="audio/*,video/*" onChange={(event) => onBrowserFiles(event)} />
      <input ref={folderRef} className="hidden-input" type="file" multiple webkitdirectory="" directory="" onChange={(event) => onBrowserFiles(event, true)} />
      {busy && <div className="busy-overlay"><div className="spinner" /><span>بنفحص المجلد ونضيف ملفاتك...</span></div>}
      {toast && <div className="toast"><Check size={16} />{toast}<button onClick={() => setToast('')}><X size={14} /></button></div>}
      {settingsOpen && <div className="modal-backdrop" onClick={() => setSettingsOpen(false)}><div className="settings-modal" onClick={(event) => event.stopPropagation()}><div className="modal-heading"><div><span className="section-kicker">TUNIFY DESKTOP</span><h2>الإعدادات والمعلومات</h2></div><button className="icon-button" onClick={() => setSettingsOpen(false)}><X size={19} /></button></div><div className="settings-row"><div className="settings-icon"><FolderOpen size={18} /></div><div><b>مكتبة الجهاز</b><span>أضف ملفات صوت وفيديو من الكمبيوتر مباشرة.</span></div><button className="outline-button small" onClick={() => { setSettingsOpen(false); chooseFolder(); }}>اختيار مجلد</button></div><div className="settings-row"><div className="settings-icon"><SlidersHorizontal size={18} /></div><div><b>الخصوصية</b><span>النسخة دي بتشغّل الملفات محلياً ومش بترفعها لأي مكان.</span></div></div><div className="settings-row"><div className="settings-icon"><CircleHelp size={18} /></div><div><b>عن النسخة</b><span>نسخة Tunify لسطح المكتب — مبنية لتشغيل ملفات الموسيقى والفيديو على Windows.</span></div></div><div className="settings-note">ملاحظة: دعم الفيديو والصوت بيعتمد على الترميزات المثبتة والمدعومة في Windows.</div></div></div>}
    </div>
  );
}

function NavItem({ icon, label, active, count, onClick }) {
  return <button className={`nav-item ${active ? 'active' : ''}`} onClick={onClick}>{React.cloneElement(icon, { size: 18 })}<span>{label}</span>{count > 0 && <small>{count}</small>}</button>;
}
function StatCard({ icon, label, value }) { return <div className="stat-card"><div className="stat-icon">{icon}</div><div><span>{label}</span><b>{value}</b></div></div>; }
function EmptyState({ onAdd, onFolder, busy, search }) {
  return <div className="empty-state"><div className="empty-icon"><FolderOpen size={27} /></div><h3>{search ? 'مفيش نتائج مطابقة' : 'ابدأ بمكتبتك الخاصة'}</h3><p>{search ? 'جرّب كلمة بحث تانية أو امسح البحث.' : 'اختار ملفات صوت أو فيديو، أو استورد مجلد كامل من الكمبيوتر.'}</p>{!search && <div className="empty-actions"><button className="primary-button compact" onClick={onAdd}><Plus size={16} /> اختيار ملفات</button><button className="outline-button small" disabled={busy} onClick={onFolder}><FolderOpen size={15} /> استيراد مجلد</button></div>}</div>;
}
function TrackList({ songs, current, playing, favorites, onPlay, onFavorite, onAddToPlaylist, onMore }) {
  return <div className="track-list"><div className="track-header"><span>#</span><span>العنوان</span><span>النوع</span><span>المجلد</span><span>إجراءات</span></div>{songs.map((song, index) => {
    const isCurrent = current?.id === song.id;
    const isFavorite = favorites.includes(song.id);
    return <div className={`track-row ${isCurrent ? 'selected' : ''}`} key={song.id} onDoubleClick={() => onPlay(song)}>
      <button className="track-index" onClick={() => onPlay(song)}>{isCurrent && playing ? <AudioLines size={16} className="playing-indicator" /> : <><span>{String(index + 1).padStart(2, '0')}</span><Play size={15} className="row-play" fill="currentColor" /></>}</button>
      <button className="track-title-cell" onClick={() => onPlay(song)}><span className={`track-art ${song.type === 'video' ? 'is-video' : ''}`}>{song.type === 'video' ? <Video size={17} /> : <Music2 size={17} />}</span><span className="track-copy"><b>{song.title}</b><small>{song.artist}</small></span></button>
      <span className={`type-pill ${song.type}`}>{song.type === 'video' ? <Video size={12} /> : <Music2 size={12} />}{song.extension}</span><span className="track-album">{song.album || '—'}</span>
      <div className="track-actions"><button className={`heart-button ${isFavorite ? 'liked' : ''}`} title="مفضلة" onClick={() => onFavorite(song)}><Heart size={16} fill={isFavorite ? 'currentColor' : 'none'} /></button><button className="row-more" title="إضافة لقائمة تشغيل" onClick={() => onAddToPlaylist(song)}><Plus size={16} /></button><button className="row-more" title="خيارات" onClick={onMore}><MoreHorizontal size={17} /></button></div>
    </div>;
  })}</div>;
}

createRoot(document.getElementById('root')).render(<React.StrictMode><App /></React.StrictMode>);
