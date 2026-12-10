import { ArrowRight, GitFork } from "lucide-react";
import { useState } from "react";
import type { FormEvent } from "react";
import { Link } from "react-router-dom";
import { authenticate, errorMessage } from "../api";

export function SignIn({ initialError, onSuccess }: { initialError: string; onSuccess: () => void }) {
  const [register, setRegister] = useState(false);
  const [busy, setBusy] = useState(false);
  const [problem, setProblem] = useState(initialError);
  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const fields = new FormData(event.currentTarget);
    setBusy(true);
    setProblem("");
    try {
      const email = String(fields.get("email"));
      const password = String(fields.get("password"));
      await authenticate(register, { email, password, ...(register && { displayName: String(fields.get("name")) }) });
      onSuccess();
    } catch (error) {
      setProblem(errorMessage(error));
    } finally {
      setBusy(false);
    }
  }

  return <main className="center">
    <section className="auth-card">
      <div className="brand"><span className="brand-mark"><GitFork size={19} /></span>FlowForge</div>
      <h1>{register ? "Criar conta" : "Entrar"}</h1>
      <form onSubmit={submit}>
        {register && <label>Nome<input name="name" autoComplete="name" required maxLength={100} /></label>}
        <label>E-mail<input name="email" type="email" autoComplete="email" required maxLength={254} /></label>
        <label>Senha<input name="password" type="password" required maxLength={72}
          minLength={register ? 12 : undefined} autoComplete={register ? "new-password" : "current-password"} /></label>
        {problem && <p className="error-text" role="alert">{problem}</p>}
        <button className="primary" disabled={busy}>{busy ? "Aguarde…" : register ? "Criar conta" : "Entrar"}<ArrowRight size={16} /></button>
      </form>
      <button className="text-button" onClick={() => { setRegister(!register); setProblem(""); }}>
        {register ? "Já tenho conta" : "Criar uma conta"}
      </button>
      <Link to="/templates">Explorar templates</Link>
      <Link to="/demo">Abrir demonstração</Link>
    </section>
  </main>;
}
