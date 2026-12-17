/** Clock time as shown on chat lines and tickets, in the device's own 12- or 24-hour style ("7:42 PM" or "19:42"). */
export function timeLabel(date: Date | number | string = new Date()) {
  return new Date(date).toLocaleTimeString([], { hour: "numeric", minute: "2-digit" });
}

/** Date + time for logs ("Nov 4, 7:42 PM"). */
export function dateTimeLabel(date: Date | number | string) {
  return new Date(date).toLocaleString([], {
    month: "short",
    day: "numeric",
    hour: "numeric",
    minute: "2-digit",
  });
}
