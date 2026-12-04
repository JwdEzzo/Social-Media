import type { LoginResponse } from "@/types/response-types";
import { createSlice, type PayloadAction } from "@reduxjs/toolkit";
import type { AuthState } from "@/api/auth/authApi";

const loadAuthFromStorage = (): AuthState => {
  try {
    const token = localStorage.getItem("token");
    const username = localStorage.getItem("username");

    if (token && username) {
      return {
        token,
        username,
        isAuthenticated: true,
      };
    }
  } catch (error) {
    console.error("Error loading auth from storage:", error);
  }

  return {
    token: null,
    username: null,
    isAuthenticated: false,
  };
};

const initialState: AuthState = loadAuthFromStorage();

const authSlice = createSlice({
  name: "auth",
  initialState,
  reducers: {
    setCredentials: (state, action: PayloadAction<LoginResponse>) => {
      const { token, username } = action.payload;
      state.token = token;
      state.username = username;
      state.isAuthenticated = true;

      localStorage.setItem("token", token);
      localStorage.setItem("username", username);
    },
    logout: (state) => {
      state.token = null;
      state.username = null;
      state.isAuthenticated = false;

      localStorage.removeItem("token");
      localStorage.removeItem("username");
    },
  },
});

export const { setCredentials, logout } = authSlice.actions;
export default authSlice.reducer;
