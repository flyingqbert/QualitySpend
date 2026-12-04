import type { Metadata, Viewport } from "next";
import Script from "next/script";
import type { ReactNode } from "react";
import "@/ui/global.css";
import { Providers } from "@/shell/Providers";
import { inter, spaceGrotesk } from "./fonts";

export const metadata: Metadata = {
  title: "QualitySpend",
  description: "Family budgeting",
};

export const viewport: Viewport = {
  themeColor: [
    { media: "(prefers-color-scheme: light)", color: "#F6F6F3" },
    { media: "(prefers-color-scheme: dark)", color: "#111214" },
  ],
};

export default function RootLayout({ children }: { children: ReactNode }) {
  return (
    // public/theme.js sets data-theme before first paint, so React sees an attribute it didn't render.
    <html lang="en" className={`${inter.variable} ${spaceGrotesk.variable}`} suppressHydrationWarning>
      <body>
        {/* A file, not inline code: CSP allows 'self' scripts (PLAN §6). */}
        <Script src="/theme.js" strategy="beforeInteractive" />
        <Providers>{children}</Providers>
      </body>
    </html>
  );
}
