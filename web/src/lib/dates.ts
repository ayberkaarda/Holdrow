/** What is said about a date, in the time zone of the hall. Made on the server, so that every browser shows the same. */
function parts(iso: string, zone: string): Record<string, string> {
  const format = new Intl.DateTimeFormat('en-GB', {
    timeZone: zone,
    weekday: 'long',
    day: 'numeric',
    month: 'long',
    year: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
    hourCycle: 'h23',
  });
  return Object.fromEntries(format.formatToParts(new Date(iso)).map((part) => [part.type, part.value]));
}

/** Saturday 13 March 2027 */
export function longDay(iso: string, zone: string): string {
  const { weekday, day, month, year } = parts(iso, zone);
  return `${weekday} ${day} ${month} ${year}`;
}

/** Sat 13 March 2027 */
export function shortDay(iso: string, zone: string): string {
  return longDay(iso, zone).replace(/^(\w{3})\w*/, '$1');
}

/** 20:00 */
export function time(iso: string, zone: string): string {
  const { hour, minute } = parts(iso, zone);
  return `${hour}:${minute}`;
}
