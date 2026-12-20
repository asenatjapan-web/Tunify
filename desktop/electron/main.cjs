const { app, BrowserWindow, dialog, ipcMain } = require('electron');
const fs = require('node:fs/promises');
const path = require('node:path');
const { pathToFileURL } = require('node:url');

const AUDIO_EXTENSIONS = new Set([
  '.mp3', '.m4a', '.aac', '.wav', '.flac', '.ogg', '.opus', '.wma', '.aiff', '.aif', '.alac', '.ape', '.amr', '.mid', '.midi'
]);
const VIDEO_EXTENSIONS = new Set([
  '.mp4', '.m4v', '.mkv', '.mov', '.avi', '.webm', '.wmv', '.flv', '.mpg', '.mpeg', '.3gp', '.ts', '.m2ts', '.ogv'
]);
const MEDIA_EXTENSIONS = new Set([...AUDIO_EXTENSIONS, ...VIDEO_EXTENSIONS]);
const MAX_MEDIA_ITEMS = 10_000;

let mainWindow;
let launchFiles = process.argv.slice(1).filter((arg) => MEDIA_EXTENSIONS.has(path.extname(arg).toLowerCase()));
const hasSingleInstance = app.requestSingleInstanceLock();

if (!hasSingleInstance) {
  app.quit();
} else {
  app.on('second-instance', (_event, argv) => {
    const incoming = argv.filter((arg) => MEDIA_EXTENSIONS.has(path.extname(arg).toLowerCase()));
    if (incoming.length && mainWindow && !mainWindow.isDestroyed()) {
      mainWindow.webContents.send('media:launch-files', incoming);
    }
    if (mainWindow) {
      if (mainWindow.isMinimized()) mainWindow.restore();
      mainWindow.focus();
    }
  });

  app.whenReady().then(() => {
    createWindow();
    app.on('activate', () => {
      if (BrowserWindow.getAllWindows().length === 0) createWindow();
    });
  });

  app.on('window-all-closed', () => {
    if (process.platform !== 'darwin') app.quit();
  });
}

function createWindow() {
  mainWindow = new BrowserWindow({
    width: 1440,
    height: 900,
    minWidth: 960,
    minHeight: 640,
    backgroundColor: '#0b0d12',
    title: 'Tunify',
    autoHideMenuBar: true,
    webPreferences: {
      preload: path.join(__dirname, 'preload.cjs'),
      contextIsolation: true,
      nodeIntegration: false,
      sandbox: true,
    },
  });

  if (app.isPackaged) {
    mainWindow.loadFile(path.join(__dirname, '..', 'dist', 'index.html'));
  } else {
    mainWindow.loadURL('http://127.0.0.1:5173');
  }
}

function mediaRecord(filePath, stats) {
  const extension = path.extname(filePath).toLowerCase();
  const type = VIDEO_EXTENSIONS.has(extension) ? 'video' : 'audio';
  const basename = path.basename(filePath, extension);
  return {
    id: filePath,
    title: basename,
    artist: 'ملف من الجهاز',
    album: path.basename(path.dirname(filePath)),
    extension: extension.slice(1).toUpperCase(),
    type,
    src: pathToFileURL(filePath).href,
    path: filePath,
    size: stats.size,
    addedAt: stats.mtimeMs,
  };
}

async function scanDirectory(root) {
  const results = [];
  const pending = [root];
  while (pending.length && results.length < MAX_MEDIA_ITEMS) {
    const directory = pending.pop();
    let entries;
    try {
      entries = await fs.readdir(directory, { withFileTypes: true });
    } catch {
      continue;
    }
    for (const entry of entries) {
      if (results.length >= MAX_MEDIA_ITEMS) break;
      const filePath = path.join(directory, entry.name);
      if (entry.isDirectory()) {
        if (!entry.name.startsWith('.') && entry.name !== 'System Volume Information' && entry.name !== '$RECYCLE.BIN') pending.push(filePath);
      } else if (entry.isFile() && MEDIA_EXTENSIONS.has(path.extname(entry.name).toLowerCase())) {
        try {
          const stats = await fs.stat(filePath);
          results.push(mediaRecord(filePath, stats));
        } catch {
          // Skip files that disappear or are inaccessible while scanning.
        }
      }
    }
  }
  return results;
}

ipcMain.handle('media:choose-files', async () => {
  const result = await dialog.showOpenDialog(mainWindow, {
    title: 'اختار ملفات الموسيقى أو الفيديو',
    properties: ['openFile', 'multiSelections'],
    filters: [{ name: 'ملفات الوسائط', extensions: [...AUDIO_EXTENSIONS, ...VIDEO_EXTENSIONS].map((ext) => ext.slice(1)) }, { name: 'كل الملفات', extensions: ['*'] }],
  });
  if (result.canceled) return [];
  const records = [];
  for (const filePath of result.filePaths.slice(0, MAX_MEDIA_ITEMS)) {
    if (!MEDIA_EXTENSIONS.has(path.extname(filePath).toLowerCase())) continue;
    try {
      records.push(mediaRecord(filePath, await fs.stat(filePath)));
    } catch {
      // Ignore unreadable files.
    }
  }
  return records;
});

ipcMain.handle('media:choose-folder', async () => {
  const result = await dialog.showOpenDialog(mainWindow, {
    title: 'اختار مجلد الموسيقى والفيديو',
    properties: ['openDirectory'],
  });
  if (result.canceled || !result.filePaths[0]) return [];
  return scanDirectory(result.filePaths[0]);
});

ipcMain.handle('media:get-launch-files', async () => {
  const files = launchFiles;
  launchFiles = [];
  const records = [];
  for (const filePath of files) {
    try {
      records.push(mediaRecord(filePath, await fs.stat(filePath)));
    } catch {
      // The file passed by Windows may have been moved or deleted.
    }
  }
  return records;
});
