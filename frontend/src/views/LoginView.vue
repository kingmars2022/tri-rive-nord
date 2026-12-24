<script setup lang="ts">
import { ref } from "vue";
import { useRouter } from "vue-router";
import { useI18n } from "../useI18n";
import { useAuthStore, type AuthResponse } from "../stores/auth";
import { currentPreferences, useAccountStore } from "../stores/account";
import { useMunicipalityStore } from "../stores/municipality";
import { usePreferenceStore } from "../stores/preferences";
import { api, ApiError } from "../api/client";

const { t } = useI18n();
const auth = useAuthStore();
const router = useRouter();
const account = useAccountStore();
const municipalities = useMunicipalityStore();
const preferences = usePreferenceStore();

const mode = ref<"login" | "register">("login");
const email = ref("");
const password = ref("");
const error = ref("");
const submitting = ref(false);

async function onSubmit() {
  error.value = "";
  submitting.value = true;

  try {
    const credentials = { email: email.value, password: password.value };
    if (mode.value === "login") {
      auth.setSession(await api.post<AuthResponse>("/auth/login", credentials));
      account.reset();
      // The account decides from here on, so the town in the header is the
      // one whose notices this resident receives.
      await account.pull();
    } else {
      // The town already chosen in the header becomes the account's.
      const known = municipalities.current !== null && preferences.sector !== "";
      auth.setSession(
        await api.post<AuthResponse>("/auth/register", known ? { ...credentials, ...currentPreferences() } : credentials)
      );
      account.reset();
    }
    router.push("/");
  } catch (err) {
    error.value = err instanceof ApiError ? err.message : "Unexpected error";
  } finally {
    submitting.value = false;
  }
}

function toggleMode() {
  mode.value = mode.value === "login" ? "register" : "login";
  error.value = "";
}
</script>

<template>
  <section class="page">
    <h1>{{ mode === "login" ? t("auth.loginTitle") : t("auth.registerTitle") }}</h1>

    <form class="auth-form" @submit.prevent="onSubmit">
      <label>
        {{ t("auth.email") }}
        <input v-model="email" type="email" required autocomplete="email" />
      </label>
      <label>
        {{ t("auth.password") }}
        <input v-model="password" type="password" required minlength="8" autocomplete="current-password" />
      </label>

      <p v-if="error" class="auth-error">{{ error }}</p>

      <button type="submit" :disabled="submitting">
        {{ mode === "login" ? t("auth.submitLogin") : t("auth.submitRegister") }}
      </button>
    </form>

    <button type="button" class="link-button" @click="toggleMode">
      {{ mode === "login" ? t("auth.toggleToRegister") : t("auth.toggleToLogin") }}
    </button>
  </section>
</template>
