const { contextBridge, ipcRenderer } = require('electron');

contextBridge.exposeInMainWorld('tunifyDesktop', {
  chooseFiles: () => ipcRenderer.invoke('media:choose-files'),
  chooseFolder: () => ipcRenderer.invoke('media:choose-folder'),
  getLaunchFiles: () => ipcRenderer.invoke('media:get-launch-files'),
  onLaunchFiles: (callback) => {
    const listener = (_event, paths) => callback(paths);
    ipcRenderer.on('media:launch-files', listener);
    return () => ipcRenderer.removeListener('media:launch-files', listener);
  },
});
