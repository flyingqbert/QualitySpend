import localFont from "next/font/local";

// The OFL fonts Android bundles (android/app/src/main/res/font): one copy for both apps. Licenses: android/app/src/main/assets/licenses/.
export const inter = localFont({
  src: [
    { path: "../../../android/app/src/main/res/font/inter_regular.ttf", weight: "400", style: "normal" },
    { path: "../../../android/app/src/main/res/font/inter_medium.ttf", weight: "500", style: "normal" },
    { path: "../../../android/app/src/main/res/font/inter_semibold.ttf", weight: "600", style: "normal" },
  ],
  variable: "--font-inter",
  display: "swap",
  fallback: ["system-ui", "sans-serif"],
});

export const spaceGrotesk = localFont({
  src: [{ path: "../../../android/app/src/main/res/font/space_grotesk_semibold.ttf", weight: "600", style: "normal" }],
  variable: "--font-space-grotesk",
  display: "swap",
  fallback: ["system-ui", "sans-serif"],
});
