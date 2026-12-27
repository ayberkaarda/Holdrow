/** Says without colour that something needs attention. */
export function Alert({ className }: { className?: string | undefined }) {
  return (
    <svg viewBox="0 0 22 22" className={className} aria-hidden="true">
      <circle cx="11" cy="11" r="10" fill="currentColor" />
      <path d="M11 5.8V12" stroke="#fff" strokeWidth="2.4" strokeLinecap="round" />
      <circle cx="11" cy="15.7" r="1.5" fill="#fff" />
    </svg>
  );
}
