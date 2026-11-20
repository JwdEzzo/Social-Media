import { Toaster } from "sonner";
import { useTheme } from "@/components/theme/ThemeProvider";

/**
 * The one place toasts render. `toast(...)` calls anywhere in the app show
 * nothing unless this is mounted, so it lives at the root of App.
 * Follows the app's light/dark setting.
 */
export function AppToaster() {
  const { theme } = useTheme();
  return <Toaster theme={theme} position="bottom-center" richColors />;
}
