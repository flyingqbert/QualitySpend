import type { Metadata } from "next";
import { DeleteAccountScreen } from "@/features/deleteAccount/DeleteAccountScreen";
import { DELETE_ACCOUNT_PAGE } from "@/features/deleteAccount/strings";

// Public, outside the (app) group: Google Play's account-deletion link must open without the app or a session.
export const metadata: Metadata = { title: DELETE_ACCOUNT_PAGE.pageTitle };

export default function DeleteAccountPage() {
  return <DeleteAccountScreen />;
}
