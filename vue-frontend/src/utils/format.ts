import dayjs from 'dayjs'

export function formatTimestamp(timestamp: number, format = 'YYYY-MM-DD HH:mm') {
  return dayjs(timestamp).format(format)
}

