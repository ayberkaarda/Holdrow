import type { Metadata, Viewport } from 'next';
import localFont from 'next/font/local';
import type { ReactNode } from 'react';
import './globals.css';

const latin = localFont({
  src: '../fonts/host-grotesk-latin-wght-normal.woff2',
  weight: '300 800',
  display: 'swap',
  variable: '--font-latin',
  declarations: [
    {
      prop: 'unicode-range',
      value:
        'U+D, U+20-7E, U+A0-AC, U+AE-FF, U+131, U+152-153, U+2C6, U+2DA, U+2DC, U+300-301, U+303-304, U+308, U+2009, U+2013-2014, U+2018-201A, U+201C-201E, U+2022, U+2026, U+2039-203A, U+2044, U+20AC, U+2122, U+2191, U+2193, U+2212, U+2215',
    },
  ],
});

/** Only fetched for names that need it. */
const latinExt = localFont({
  src: '../fonts/host-grotesk-latin-ext-wght-normal.woff2',
  weight: '300 800',
  display: 'swap',
  preload: false,
  adjustFontFallback: false,
  variable: '--font-latin-ext',
  declarations: [
    {
      prop: 'unicode-range',
      value:
        'U+100-107, U+10A-11B, U+11E-123, U+126-130, U+132-133, U+136-137, U+139-148, U+14A-151, U+154-15B, U+15E-165, U+168-17E, U+18F, U+192, U+1CD-1CE, U+1FC-1FD, U+218-21B, U+237, U+259, U+2C7, U+2DD, U+1E80-1E85, U+1E9E, U+1EF2-1EF3, U+1EF8-1EF9, U+2020, U+20B9-20BA, U+20BD',
    },
  ],
});

export const metadata: Metadata = {
  title: { default: 'Holdrow', template: '%s | Holdrow' },
  description: 'Choose your seats. We hold them together while you pay.',
};

export const viewport: Viewport = {
  width: 'device-width',
  initialScale: 1,
  viewportFit: 'cover',
  themeColor: '#eff4f4',
};

/** Every page has a nonce of its own, so none can be made before somebody asks for it. */
export const dynamic = 'force-dynamic';

export default function Layout({ children }: { children: ReactNode }) {
  return (
    <html lang="en" className={`${latin.variable} ${latinExt.variable}`}>
      <body>{children}</body>
    </html>
  );
}
