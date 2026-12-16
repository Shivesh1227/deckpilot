import type { Metadata } from "next";
import "./globals.css";
import WarmUp from "@/components/WarmUp";

export const metadata: Metadata = {
  title: "DeckPilot by Shivesh Tripathi",
  description:
    "Build, edit and download PowerPoint decks with AI. Open your own .pptx and keep its design. Crafted by Shivesh Tripathi.",
  authors: [{ name: "Shivesh Tripathi" }],
  creator: "Shivesh Tripathi",
  applicationName: "DeckPilot",
};

export default function RootLayout({ children }: { children: React.ReactNode }) {
  return (
    <html lang="en">
      <head>
        <link rel="preconnect" href="https://fonts.googleapis.com" />
        <link rel="preconnect" href="https://fonts.gstatic.com" crossOrigin="anonymous" />
        <link
          rel="stylesheet"
          href="https://fonts.googleapis.com/css2?family=Instrument+Sans:wght@400;500;600;700&display=swap"
        />
      </head>
      <body>
        <WarmUp />
        {children}
      </body>
    </html>
  );
}
