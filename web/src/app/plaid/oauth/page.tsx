import { Suspense } from "react";
import { PlaidOAuthReturn } from "@/features/plaid/PlaidOAuthReturn";

/** Plaid's OAuth return (`/plaid/oauth/?oauth_state_id=…`): a real index.html in the static export (PLAN §10). */
export default function PlaidOAuthPage() {
  return (
    <Suspense>
      <PlaidOAuthReturn />
    </Suspense>
  );
}
