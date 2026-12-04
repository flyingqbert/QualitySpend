"use client";

import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { useState, type ReactNode } from "react";
import type { AppError } from "@/api/errors";
import { SessionProvider } from "@/auth/SessionProvider";
import { PlaidLinkProvider } from "@/features/plaid/PlaidLinkProvider";
import { ToastProvider } from "@/ui";
import { ThemeProvider } from "./theme";

declare module "@tanstack/react-query" {
  interface Register {
    defaultError: AppError;
  }
}

/** PLAN §7: 30s fresh, refetch on focus; a failed load retries once only when it may be transient. */
export function makeQueryClient() {
  return new QueryClient({
    defaultOptions: {
      queries: {
        staleTime: 30_000,
        refetchOnWindowFocus: true,
        retry: (failures, error) => failures < 1 && (error.kind === "offline" || error.kind === "server"),
      },
      mutations: { retry: false },
    },
  });
}

export function Providers({ children }: { children: ReactNode }) {
  const [client] = useState(makeQueryClient);
  return (
    <QueryClientProvider client={client}>
      <ThemeProvider>
        <SessionProvider>
          <ToastProvider>
            <PlaidLinkProvider>{children}</PlaidLinkProvider>
          </ToastProvider>
        </SessionProvider>
      </ThemeProvider>
    </QueryClientProvider>
  );
}
