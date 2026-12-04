import { Suspense } from "react";
import { TransactionsScreen } from "@/features/transactions/TransactionsScreen";
import { SkeletonList } from "@/ui";

export default function TransactionsPage() {
  // useSearchParams (filters in the URL) needs a Suspense boundary for the static export.
  return (
    <Suspense fallback={<SkeletonList rows={6} label="Loading transactions" />}>
      <TransactionsScreen />
    </Suspense>
  );
}
