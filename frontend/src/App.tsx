import "./App.css";
import { ThemeProvider } from "@/components/theme/ThemeProvider";
import { AppToaster } from "@/components/common/app-toaster";
import { store } from "./store/store";
import { Provider } from "react-redux";
import { BrowserRouter, Routes, Route } from "react-router-dom";
import Login from "@/pages/auth/Login";
import { ProtectedRoute } from "./auth/ProtectedRoute";
import EditCredentials from "@/pages/profile/EditCredentials";
import EditProfile from "@/pages/profile/EditProfile";
import HomePage from "@/pages/home/HomePage";
import SetProfile from "@/pages/profile/SetProfile";
import EditPost from "@/pages/posts/EditPost";
import { UserProfilePageRouted } from "@/pages/profile/UserProfilePage";
import { YourProfilePageRouted } from "@/pages/profile/YourProfilePage";
import { YourFollowerListRouted } from "@/pages/follow/YourFollowerList";
import { UserFollowerListRouted } from "@/pages/follow/UserFollowerList";
import { UserFollowingListRouted } from "@/pages/follow/UserFollowingList";
import { YourFollowingListRouted } from "@/pages/follow/YourFollowingList";
import NotificationPage from "@/pages/notifications/NotificationPage";
import SignUp from "@/pages/auth/SignUp";
import Layout from "@/components/layout/layout";
import SearchPage from "@/pages/search/SearchPage";

function App() {
  return (
    <ThemeProvider defaultTheme="dark" storageKey="vite-ui-theme">
      <Provider store={store}>
        <BrowserRouter>
          <Routes>
            {/* Unprotected Routes */}
            <Route path="/" element={<Login />} />
            <Route path="/signup" element={<SignUp />} />

            {/* Everything below renders inside the sidebar layout */}
            <Route element={<Layout />}>
              {/* Public, but still shows the sidebar */}
              <Route
                path="/users/:username"
                element={<UserProfilePageRouted />}
              />

              {/* Protected Routes */}
              <Route element={<ProtectedRoute />}>
                <Route path="/search" element={<SearchPage />} />

                <Route path="/notifications" element={<NotificationPage />} />

                <Route path="/home/:username" element={<HomePage />} />

                {/* The logged-in user's own pages */}
                <Route path="/me" element={<YourProfilePageRouted />} />
                <Route
                  path="/me/edit-credentials"
                  element={<EditCredentials />}
                />
                <Route path="/me/edit-profile" element={<EditProfile />} />
                <Route path="/me/set-profile" element={<SetProfile />} />
                <Route
                  path="/me/followers"
                  element={<YourFollowerListRouted />}
                />
                <Route
                  path="/me/following"
                  element={<YourFollowingListRouted />}
                />
                <Route path="/me/posts/:postId/edit" element={<EditPost />} />

                {/* Another user's follow lists */}
                <Route
                  path="/users/:username/followers"
                  element={<UserFollowerListRouted />}
                />
                <Route
                  path="/users/:username/following"
                  element={<UserFollowingListRouted />}
                />
              </Route>
            </Route>
          </Routes>
        </BrowserRouter>
        <AppToaster />
      </Provider>
    </ThemeProvider>
  );
}

export default App;
