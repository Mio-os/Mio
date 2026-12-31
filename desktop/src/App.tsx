import { BrandSpriteHost, ErrorBoundary } from "@/designsystem";
import { PetOverlayWindowApp } from "@/features/pets/PetOverlayWindowApp";
import { AppShell } from "@/shell/AppShell";
import { AuthLockGate } from "@/shell/AuthLockGate";

function isPetOverlayWindow(): boolean {
  if (typeof window === "undefined") return false;
  return new URLSearchParams(window.location.search).get("window") === "pet_overlay";
}

export function App() {
  return (
    <ErrorBoundary>
      {isPetOverlayWindow() ? (
        <PetOverlayWindowApp />
      ) : (
        <>
          <BrandSpriteHost />
          <AuthLockGate>
            <AppShell />
          </AuthLockGate>
        </>
      )}
    </ErrorBoundary>
  );
}
