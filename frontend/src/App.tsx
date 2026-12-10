import { useQueryClient } from "@tanstack/react-query";
import { GitFork, LogOut } from "lucide-react";
import { lazy, Suspense, useEffect, useState } from "react";
import { Link, Navigate, Route, Routes, useLocation } from "react-router-dom";
import { ApiUnavailableError, errorMessage, logout, restoreSession } from "./api";
import { SignIn } from "./auth/SignIn";
import { DemoPage } from "./DemoPage";
import { TemplateGallery } from "./TemplateGallery";
import { WorkspacesPage } from "./workspaces/WorkspacesPage";

const EditorPage = lazy(async () => {
  const module = await import("./editor/EditorPage");
  return { default: module.EditorPage };
});

export function App() {
  const [session, setSession] = useState<"loading" | "anonymous" | "connected" | "unavailable">("loading");
  const [sessionAttempt, setSessionAttempt] = useState(0);
  const [problem, setProblem] = useState("");
  const cache = useQueryClient();
  const { pathname } = useLocation();
  const publicGallery = pathname === "/templates";
  const portfolio = import.meta.env.VITE_PORTFOLIO_DEMO === "true";
  const publicDemo = pathname === "/demo" || portfolio;

  useEffect(() => {
    if (publicGallery || publicDemo) return;
    let active = true;
    restoreSession().then((connected) => {
      if (active) {
        setProblem("");
        setSession(connected ? "connected" : "anonymous");
      }
    }).catch((error: unknown) => {
      if (active) {
        setProblem(errorMessage(error));
        setSession(error instanceof ApiUnavailableError ? "unavailable" : "anonymous");
      }
    });
    return () => { active = false; };
  }, [publicGallery, publicDemo, sessionAttempt]);

  if (publicGallery) return <main className="public-templates">
    <Link to="/demo">← Demonstração</Link>
    <TemplateGallery />
  </main>;
  if (publicDemo) return <DemoPage fullAppUrl={portfolio ? import.meta.env.VITE_FLOWFORGE_APP_URL : "/"} />;
  if (session === "loading") return <main className="center" role="status">Verificando sessão…</main>;
  if (session === "unavailable") return <main className="center">
    <section className="auth-card">
      <div className="brand"><span className="brand-mark"><GitFork size={19} /></span>FlowForge</div>
      <h1>Servidor indisponível</h1>
      <p role="alert">{problem}</p>
      <button className="primary" onClick={() => {
        setProblem("");
        setSession("loading");
        setSessionAttempt((attempt) => attempt + 1);
      }}>Tentar novamente</button>
      <Link to="/templates">Explorar templates</Link>
      <Link to="/demo">Abrir demonstração</Link>
    </section>
  </main>;
  if (session === "anonymous") return <SignIn initialError={problem} onSuccess={() => {
    setProblem("");
    setSession("connected");
  }} />;

  return <>
    <header className="app-bar">
      <Link className="brand" to="/"><span className="brand-mark"><GitFork size={19} /></span>FlowForge</Link>
      <div className="app-actions">
        {problem && <span role="alert">{problem}</span>}
        <button onClick={async () => {
          try {
            await logout();
            cache.clear();
            setSession("anonymous");
          } catch (error) {
            setProblem(errorMessage(error));
          }
        }}><LogOut size={16} /> Sair</button>
      </div>
    </header>
    <Routes>
      <Route path="/" element={<WorkspacesPage />} />
      <Route path="/workspaces/:workspaceId" element={<WorkspacesPage />} />
      <Route path="/workflows/:workflowId" element={
        <Suspense fallback={<main className="center" role="status">Carregando editor…</main>}><EditorPage /></Suspense>
      } />
      <Route path="*" element={<Navigate to="/" replace />} />
    </Routes>
  </>;
}
