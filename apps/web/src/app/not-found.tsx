import Link from "next/link";
import { EmptyState } from "@/ui/parts";

/** The same page for "does not exist" and "not visible to you", like the API's 404. */
export default function NotFound() {
  return (
    <EmptyState icon="search" title="Page not found">
      <p>It does not exist, or you do not have access to it.</p>
      <Link className="button" href="/dashboard">Go to the dashboard</Link>
    </EmptyState>
  );
}
