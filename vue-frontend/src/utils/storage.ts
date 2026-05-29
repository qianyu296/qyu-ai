export function getStorageItem<T>(key: string, fallback: T): T {
  const value = localStorage.getItem(key)
  if (!value) {
    return fallback
  }

  try {
    return JSON.parse(value) as T
  } catch {
    return fallback
  }
}

export function setStorageItem<T>(key: string, value: T) {
  localStorage.setItem(key, JSON.stringify(value))
}

export function removeStorageItem(key: string) {
  localStorage.removeItem(key)
}

