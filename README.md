# DevPilot

### AI-Powered Repository Intelligence and Conversational Code Assistant

DevPilot is an AI-powered developer tool that connects to GitHub repositories and helps developers understand their codebases through context-aware conversations and AI-powered code analysis.

## Key Features

### 1. GitHub Integration
- GitHub OAuth authentication.
- Connect authorized GitHub repositories.
- Retrieve repository source files.

### 2. Repository Indexing
- Synchronize repository source code.
- Process eligible source files.
- Generate code chunks and embeddings.
- Store embeddings using PostgreSQL and pgvector.

### 3. AI-Powered Codebase Chat
- Ask questions about indexed repositories.
- Generate context-aware answers using RAG.
- Provide source-code citations.
- Stream responses using Server-Sent Events (SSE).
- Maintain multiple chat sessions.

### 4. AI Bug Detection
Backend implementation added; runtime verification pending.

- Detect potential bugs in repository source code.
- Classify severity: Critical, High, Medium and Low.
- Identify file paths and suggested line numbers.
- Explain bugs and their potential impact.
- Suggest possible fixes.
- Provide AI confidence estimates.

### 5. AI Code Optimization
Backend implementation added; runtime verification pending.

- Identify potentially inefficient code.
- Suggest alternative implementations.
- Compare estimated time and space complexity.
- Explain performance trade-offs.

Complexity values are estimates, not benchmark measurements.

### 6. AI Fix Preview
Backend implementation added; runtime verification pending.

- Generate proposed code replacements.
- Return unified diff previews.
- Explain potential risks.
- Suggest tests to run.

The current implementation only generates previews. It does not apply changes automatically.

## Technology Stack

**Frontend**
- Next.js
- React
- TypeScript
- Tailwind CSS
- TanStack Query

**Backend**
- Java
- Spring Boot
- Spring Security
- Spring Data JPA
- Spring AI
- REST APIs
- Server-Sent Events

**AI and Database**
- Groq API
- Cloudflare AI Embeddings
- PostgreSQL
- pgvector
- Retrieval-Augmented Generation (RAG)

**Integration**
- GitHub OAuth
- GitHub REST API

## System Architecture

The repository chat workflow:

1. User authenticates through GitHub.
2. User selects an authorized repository.
3. DevPilot retrieves eligible source files.
4. Source code is chunked and embedded.
5. Embeddings are stored in PostgreSQL with pgvector.
6. User asks a repository-related question.
7. Relevant code context is retrieved.
8. AI generates a context-aware response.
9. Response is streamed to the frontend with citations.

## Repository Analysis Scope

The current code analysis implementation has bounded source retrieval:

- Maximum 30 eligible source files.
- Maximum 12,000 characters per file.
- Maximum 100,000 characters across the analysis context.

Large repositories may not be completely covered. AI-generated findings and line numbers should be reviewed against the actual source.

## Project Structure

```text
devpilot/
├── backend/
│   └── src/main/java/devpilot/backend/
├── client/
│   ├── app/
│   ├── components/
│   ├── hooks/
│   └── lib/
├── README.md
└── DevPilot Conversational Codebase Architecture.png
