// Fills a LOCAL Nexus with one simulated company: 100 people, 42 projects and their work.
// Do not run it directly: scripts/local-demo-data.sh makes a backup and starts an API for it.
//
// Everything goes through the API, so permissions, workflows, audit and notifications are the real
// ones. Names are invented, and every address uses a reserved domain (.example) that cannot exist.
// The fixed seed makes every run similar, not identical. Only issues have older dates (the
// import accepts them): comments, deployments and incidents happen while this runs.
import { env, exit } from "node:process";

const API = env.NEXUS_DEMO_API ?? "";
const PASSWORD = env.NEXUS_DEMO_PASSWORD ?? "";
if (!/^http:\/\/127\.0\.0\.1:\d+$/.test(API) || PASSWORD.length < 12) {
  console.error("Run scripts/local-demo-data.sh instead.");
  exit(1);
}
const DOMAIN = "aurora.example";
const SLUG = "aurora-demo";
const DAY = 86_400_000;

// --- repeatable choices
let state = 20261201;
function random() {   // mulberry32
  state = (state + 0x6d2b79f5) | 0;
  let t = Math.imul(state ^ (state >>> 15), 1 | state);
  t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
  return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
}
const int = (min, max) => min + Math.floor(random() * (max - min + 1));
const pick = (list) => list[int(0, list.length - 1)];
const chance = (p) => random() < p;
function sample(list, n) {
  const copy = [...list];
  for (let i = copy.length - 1; i > 0; i--) {
    const j = int(0, i);
    [copy[i], copy[j]] = [copy[j], copy[i]];
  }
  return copy.slice(0, n);
}
function weighted(options) {
  let left = random() * options.reduce((sum, [, weight]) => sum + weight, 0);
  for (const [value, weight] of options) if ((left -= weight) < 0) return value;
  return options[0][0];
}

async function call(method, path, body, as, expected = [200, 201, 202, 204]) {
  const response = await fetch(API + path, {
    method, redirect: "error", signal: AbortSignal.timeout(60_000),
    headers: { ...(body ? { "Content-Type": "application/json" } : {}), ...(as ? { Authorization: `Bearer ${as.token}` } : {}) },
    body: body ? JSON.stringify(body) : undefined,
  });
  const text = await response.text();
  if (!expected.includes(response.status)) throw new Error(`${method} ${path} -> ${response.status} ${text.slice(0, 300)}`);
  return text ? JSON.parse(text) : null;
}

/** Runs `work` for every item, a few at a time. All random choices are made BEFORE calling it. */
async function each(items, work, parallel = 6) {
  let next = 0;
  await Promise.all(Array.from({ length: parallel }, async () => {
    while (next < items.length) await work(items[next++]);
  }));
}
const step = (text) => console.log(text);

// --- content
const FIRST = ["Ana", "Bruno", "Camila", "Diego", "Elisa", "Felipe", "Gabriela", "Heitor", "Isabela", "João", "Karina", "Lucas",
  "Mariana", "Natália", "Otávio", "Patrícia", "Rafael", "Sofia", "Thiago", "Vitória"];
const LAST = ["Araújo", "Barros", "Conceição", "Duarte", "Esteves"];
const TEAMS = [
  ["Plataforma", "plataforma"], ["Pagamentos", "pagamentos"], ["Mobile", "mobile"], ["Dados", "dados"],
  ["Segurança", "seguranca"], ["Experiência do Cliente", "experiencia"], ["Logística", "logistica"], ["Infraestrutura", "infra"],
];
const PROJECTS = [
  ["Loja virtual", "LOJA"], ["Checkout", "CHK"], ["Gateway de pagamentos", "PAG"], ["Aplicativo Android", "AND"],
  ["Aplicativo iOS", "IOS"], ["Portal do cliente", "PORTAL"], ["Central de atendimento", "SAC"], ["Catálogo de produtos", "CAT"],
  ["Busca", "BUSCA"], ["Recomendações", "REC"], ["Controle de estoque", "EST"], ["Rastreio de entregas", "RAST"],
  ["Roteirização", "ROTA"], ["Emissão de notas fiscais", "NFE"], ["Conciliação financeira", "CONC"], ["Antifraude", "FRAUDE"],
  ["Login único", "SSO"], ["Gestão de acessos", "IAM"], ["Notificações", "NOTIF"], ["E-mail marketing", "MKT"],
  ["Programa de fidelidade", "FIEL"], ["Cupons e promoções", "PROMO"], ["Painel administrativo", "ADMIN"], ["API pública", "API"],
  ["Integrações com parceiros", "PARC"], ["Data lake", "LAKE"], ["Relatórios gerenciais", "BI"], ["Previsão de demanda", "PREV"],
  ["Observabilidade", "OBS"], ["Esteira de deploy", "CICD"], ["Migração para a nuvem", "NUVEM"], ["Gestão de custos", "CUSTO"],
  ["Backup e recuperação", "BKP"], ["Design system", "DS"], ["Site institucional", "SITE"], ["Intranet", "INTRA"],
  ["Recrutamento", "RH"], ["Adequação à LGPD", "LGPD"], ["Testes automatizados", "QA"], ["Sistema legado de pedidos", "LEGADO"],
  ["Piloto de assinaturas", "ASSIN"], ["Campanha de Natal 2025", "NATAL"],
];
const ARCHIVED = new Set(["LEGADO", "ASSIN", "NATAL"]);
const VERBS = ["Corrigir", "Melhorar", "Revisar", "Documentar", "Automatizar", "Refatorar", "Investigar", "Adicionar testes para",
  "Reduzir o tempo de", "Padronizar", "Monitorar", "Atualizar"];
const OBJECTS = ["a validação do formulário", "o carregamento da página inicial", "a exportação para CSV", "o cálculo do frete",
  "as mensagens de erro", "a paginação da listagem", "o cache de consultas", "a sincronização noturna", "o envio de e-mails",
  "a tela de configurações", "o controle de permissões", "a integração com o parceiro", "o relatório mensal",
  "a renovação da sessão", "o upload de imagens", "a busca com acentos", "o consumo de memória", "a fila de processamento",
  "o layout em telas pequenas", "a política de repetição", "o contraste das cores", "a migração do banco de dados"];
const CONTEXTS = ["", "", "", " no celular", " em horários de pico", " para clientes novos", " na versão 2", " após a última versão",
  " no ambiente de staging", " quando a conexão cai"];
const DETAILS = ["Vários clientes relataram o problema nesta semana.", "Só acontece de vez em quando. Precisamos de mais logs.",
  "Faz parte do objetivo deste trimestre.", "Foi pedido pela equipe de atendimento.", "Depende da revisão de segurança.",
  "Há uma solução temporária, mas ela precisa ser feita à mão."];
const COMMENTS = ["Consegui reproduzir aqui.", "Vou olhar isso hoje à tarde.", "Abri uma correção. Alguém pode revisar?",
  "Isso depende da outra equipe. Já falei com eles.", "Testei em staging e funcionou.", "Podemos deixar para a próxima semana?",
  "Encontrei a causa: o tempo limite estava curto demais.", "Faltou tratar o caso em que o campo vem vazio.",
  "Atualizei a descrição com os passos.", "Ótimo trabalho! Só faltam os testes.",
  "Os números melhoraram, mas ainda não chegamos à meta.\n\nAntes: 840 ms\nDepois: 310 ms"];
const LABELS = [["bug", "#D73A4A"], ["melhoria", "#0E8A16"], ["documentação", "#0075CA"], ["segurança", "#B60205"],
  ["desempenho", "#FBCA04"], ["acessibilidade", "#5319E7"], ["dívida técnica", "#8B5A2B"], ["cliente", "#1D76DB"]];
const INCIDENTS = ["Erros ao finalizar compras", "Lentidão no login", "Fila de mensagens acumulada", "Falha no envio de e-mails",
  "Página inicial fora do ar", "Relatórios com dados atrasados", "Certificado perto de vencer", "Uso alto de memória"];
const PATH = ["ACKNOWLEDGED", "INVESTIGATING", "MITIGATED", "RESOLVED"];

// --- people
const names = FIRST.flatMap((first) => LAST.map((last) => `${first} ${last}`));   // 100 different names
const people = sample(names, names.length).map((name, i) => ({
  name, role: i === 0 ? "OWNER" : i < 6 ? "ADMIN" : "MEMBER",
  email: `${name.normalize("NFD").replace(/\p{M}/gu, "").toLowerCase().replace(" ", ".")}@${DOMAIN}`,
}));
const owner = people[0];
const managers = people.slice(0, 6);

step("Creating 100 accounts...");
const first = await fetch(`${API}/auth/register`, {
  method: "POST", headers: { "Content-Type": "application/json" },
  body: JSON.stringify({ email: owner.email, password: PASSWORD, displayName: owner.name }),
});
if (first.status === 409) {
  console.error("This database already has the simulated company. Nothing was changed.");
  exit(3);
}
if (!first.ok) throw new Error(`register -> ${first.status}`);
owner.id = (await first.json()).id;
await each(people.slice(1), async (person) => {
  person.id = (await call("POST", "/auth/register", { email: person.email, password: PASSWORD, displayName: person.name })).id;
});
await each(people, async (person) => {
  person.token = (await call("POST", "/auth/login", { email: person.email, password: PASSWORD })).accessToken;
});

step("Creating the company and its teams...");
const org = (await call("POST", "/organizations", { name: "Aurora Simulada", slug: SLUG }, owner)).id;
for (const person of people.slice(1)) {
  await call("POST", `/organizations/${org}/members`, { email: person.email, role: person.role }, owner);
}
const shuffled = sample(people, people.length);
for (const [i, [name, slug]] of TEAMS.entries()) {
  const team = { members: shuffled.filter((_, j) => j % TEAMS.length === i) };
  team.id = (await call("POST", `/organizations/${org}/teams`, { name, slug, description: `Equipe de ${name}.` }, owner)).id;
  TEAMS[i].team = team;
  for (const person of team.members) await call("PUT", `/organizations/${org}/teams/${team.id}/members/${person.id}`, null, owner);
}

step(`Creating ${PROJECTS.length} projects...`);
const projects = PROJECTS.map(([name, key], i) => {
  const manager = managers[i % managers.length];
  const isPrivate = i % 4 === 3;
  const members = sample([...new Set([...TEAMS[i % TEAMS.length].team.members, ...sample(people, 6)])], int(6, 14))
    .filter((person) => person !== manager);
  return {
    name, key, manager, isPrivate, members,
    // Who may be assigned or comment: with a private project, only people who can see it.
    workers: isPrivate ? [manager, ...members] : [...members, ...members, ...sample(people, 10)],
    history: i < 6 ? int(130, 190) : i < 20 ? int(40, 90) : int(8, 35),   // a few busy projects, many small ones
    recent: ARCHIVED.has(key) ? 0 : int(2, i < 6 ? 14 : 7),
  };
});
for (const project of projects) {
  project.id = (await call("POST", "/projects", {
    organizationId: org, name: project.name, key: project.key, visibility: project.isPrivate ? "PRIVATE" : "ORGANIZATION",
    description: `${project.name} da Aurora Tecnologia. Dados simulados.`,
  }, project.manager)).id;
  for (const person of project.members) {
    await call("POST", `/projects/${project.id}/members`, { email: person.email }, project.manager);
  }
  if (chance(0.7)) {
    await call("PUT", `/projects/${project.id}/repository`, { url: `https://git.${DOMAIN}/aurora/${project.key.toLowerCase()}` }, project.manager);
  }
}

// --- issues
const title = () => `${pick(VERBS)} ${pick(OBJECTS)}${pick(CONTEXTS)}`;
const priority = () => weighted([["LOW", 25], ["MEDIUM", 45], ["HIGH", 23], ["CRITICAL", 7]]);
function pastIssue(n) {
  const age = Math.floor(365 * random() ** 1.4) + 1;   // more recent ones than old ones
  const status = age > 90
    ? weighted([["DONE", 78], ["CANCELLED", 12], ["BACKLOG", 8], ["TODO", 2]])
    : weighted([["DONE", 38], ["CANCELLED", 5], ["BACKLOG", 24], ["TODO", 15], ["IN_PROGRESS", 12], ["IN_REVIEW", 6]]);
  return {
    externalId: `demo:${n}`, title: title(), description: chance(0.8) ? `${pick(DETAILS)}\n\n${pick(DETAILS)}` : undefined,
    status, priority: priority(), createdAt: new Date(Date.now() - age * DAY - int(0, DAY - 1)).toISOString(),
    labels: sample(LABELS, weighted([[0, 25], [1, 45], [2, 22], [3, 8]])).map(([name, color]) => ({ name, color })),
  };
}

step("Creating issues from the last year...");
for (const project of projects) {
  const items = Array.from({ length: project.history }, (_, n) => pastIssue(n))
    .sort((a, b) => a.createdAt.localeCompare(b.createdAt));
  for (let i = 0; i < items.length; i += 100) {
    await call("POST", `/projects/${project.id}/issue-imports`,
      { source: "CSV", dryRun: false, items: items.slice(i, i + 100) }, project.manager);
  }
}

step("Creating today's issues, as different people...");
const recent = projects.flatMap((project) => Array.from({ length: project.recent }, () => ({
  project, by: pick(project.workers), body: { projectId: project.id, title: title(), description: pick(DETAILS), priority: priority() },
})));
await each(recent, ({ by, body }) => call("POST", "/issues", body, by));

step("Assigning issues and commenting on them...");
const tasks = [];
for (const project of projects) {
  for (let cursor = ""; cursor !== null;) {
    const page = await call("GET", `/projects/${project.id}/issues?sort=createdAt&limit=100${cursor && `&cursor=${encodeURIComponent(cursor)}`}`, null, project.manager);
    for (const issue of page.items) {
      const open = !["DONE", "CANCELLED"].includes(issue.status);
      const active = ["IN_PROGRESS", "IN_REVIEW"].includes(issue.status);
      tasks.push({
        issue, by: pick(project.workers), assignee: chance(active ? 1 : open ? 0.55 : 0.4) ? pick(project.workers) : null,
        comments: Array.from({ length: open ? weighted([[0, 45], [1, 25], [2, 18], [5, 12]]) : weighted([[0, 85], [1, 15]]) },
          () => ({ by: pick(project.workers), body: pick(COMMENTS) })),
      });
    }
    cursor = page.nextCursor ?? null;
  }
}
await each(tasks, async ({ issue, by, assignee, comments }) => {
  if (assignee) await call("PUT", `/issues/${issue.id}/assignee`, { assigneeId: assignee.id, expectedVersion: issue.version }, by);
  for (const comment of comments) await call("POST", `/issues/${issue.id}/comments`, { body: comment.body }, comment.by);
});

// --- operations
step("Creating environments, deployments, alerts and incidents...");
const operated = projects.filter((project, i) => !ARCHIVED.has(project.key) && i % 5 !== 4).map((project, i) => ({
  project, automate: i % 3 === 0, alert: i % 3 === 1,
  releases: ["staging", "producao"].flatMap((environment) => Array.from({ length: int(1, 4) }, (_, n) => ({
    environment, release: `${1 + (i % 4)}.${n}.${int(0, 9)}${weighted([["", 80], ["+fail-test", 10], ["+fail-verify", 10]])}`,
  }))),
  incidents: Array.from({ length: weighted([[0, 30], [1, 40], [2, 30]]) }, () => ({
    title: pick(INCIDENTS), severity: weighted([["SEV1", 8], ["SEV2", 22], ["SEV3", 45], ["SEV4", 25]]),
    by: pick(project.workers), stop: int(0, PATH.length),
  })),
}));
await each(operated, async ({ project, automate, alert, releases, incidents }) => {
  const home = `/projects/${project.id}`;
  const { manager } = project;
  const environments = {};
  for (const [name, tier] of [["desenvolvimento", "DEVELOPMENT"], ["staging", "STAGING"], ["producao", "PRODUCTION"]]) {
    environments[name] = (await call("POST", `${home}/environments`, { name, tier }, manager)).id;
  }
  if (automate) {
    await call("POST", `${home}/automations`, {
      name: "Abrir incidente se o deploy falhar", trigger: "DEPLOYMENT_FINISHED", statuses: ["FAILED", "ROLLED_BACK"], severity: "SEV2",
    }, manager);
    await call("POST", `${home}/automations`, {
      name: "Lembrar o procedimento", trigger: "INCIDENT_OPENED", note: "Siga o procedimento da equipe e avise o atendimento.",
    }, manager);
  }
  for (const { environment, release } of releases) {   // one at a time: an environment runs one deployment
    const started = await call("POST", `${home}/environments/${environments[environment]}/deployments`, { release }, manager);
    for (let waited = 0; ; waited++) {
      const { status } = (await call("GET", `${home}/deployments/${started.id}`, null, manager)).deployment;
      if (["SUCCEEDED", "FAILED", "ROLLED_BACK", "ROLLBACK_FAILED", "CANCELLED"].includes(status)) break;
      if (waited > 300) throw new Error(`deployment ${started.id} is stuck in ${status}`);
      await new Promise((resolve) => setTimeout(resolve, 400));
    }
  }
  if (alert) {
    await call("POST", `${home}/alert-rules`, {
      metric: "error_rate", comparator: "GT", threshold: 5, severity: "SEV2", environmentId: environments.producao,
    }, manager);
    for (const value of [1.2, 2.4, 8.7]) {   // the last one opens an incident
      await call("POST", `${home}/metric-samples`, { metric: "error_rate", value, environmentId: environments.producao }, manager);
    }
  }
  for (const { title: name, severity, by, stop } of incidents) {
    let incident = await call("POST", `${home}/incidents`, { title: name, severity, environmentId: environments.producao }, by);
    for (const status of PATH.slice(0, stop)) {
      // Read it again: an automation may have added a note since.
      incident = await call("GET", `${home}/incidents/${incident.id}`, null, by);
      await call("POST", `${home}/incidents/${incident.id}/status`,
        { status, expectedVersion: incident.version }, by);
      if (status === "INVESTIGATING") {
        await call("POST", `${home}/incidents/${incident.id}/notes`, { text: "Causa provável: a última mudança de configuração." }, by);
      }
    }
  }
}, 8);

step("Archiving finished projects...");
for (const project of projects.filter(({ key }) => ARCHIVED.has(key))) {
  await call("POST", `/projects/${project.id}/archive`, null, project.manager);
}
const member = people.find((person) => person.role === "MEMBER");
console.log(`Accounts to try: ${owner.email} (owner), ${managers[1].email} (admin), ${member.email} (member)`);
console.log("Done.");
