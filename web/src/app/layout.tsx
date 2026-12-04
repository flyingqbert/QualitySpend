import type { Metadata, Viewport } from "next";
import type { ReactNode } from "react";
import "@/ui/global.css";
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
    <html lang="en" className={`${inter.variable} ${spaceGrotesk.variable}`}>
      <body>{children}</body>
    </html>
  );
}
