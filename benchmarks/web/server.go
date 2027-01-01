// The API of the web benchmark, as 'run.py' describes it. Usage: server PORT
// Only the standard library: net/http, with a goroutine for each connection, and encoding/json.
package main

import (
	"encoding/json"
	"fmt"
	"log"
	"net/http"
	"os"
	"strconv"
	"sync"
)

type User struct {
	ID     int    `json:"id"`
	Name   string `json:"name"`
	Email  string `json:"email"`
	Age    int    `json:"age"`
	Active bool   `json:"active"`
}

type NewUser struct {
	Name   string `json:"name"`
	Email  string `json:"email"`
	Age    int    `json:"age"`
	Active bool   `json:"active"`
}

type Problem struct {
	Title  string `json:"title"`
	Status int    `json:"status"`
	Detail string `json:"detail"`
}

// POST writes to the 1000 ids after the first users in turn, so the store stays this small.
const (
	count = 10000
	slots = 1000
)

type Store struct {
	sync.RWMutex
	users  map[int]User
	posted int
}

func send(w http.ResponseWriter, status int, kind string, value any) {
	body, err := json.Marshal(value)
	if err != nil {
		http.Error(w, err.Error(), http.StatusInternalServerError)
		return
	}
	w.Header().Set("Content-Type", kind)
	w.WriteHeader(status)
	w.Write(body)
}

func problem(w http.ResponseWriter, status int, detail string) {
	send(w, status, "application/problem+json", Problem{http.StatusText(status), status, detail})
}

func missing(w http.ResponseWriter, _ *http.Request) {
	problem(w, http.StatusNotFound, "there is nothing at this address")
}

func (s *Store) find(w http.ResponseWriter, r *http.Request) {
	id, err := strconv.Atoi(r.PathValue("id"))
	if err != nil {
		problem(w, http.StatusBadRequest, fmt.Sprintf("id: expected a whole number, found %q", r.PathValue("id")))
		return
	}
	s.RLock()
	user, ok := s.users[id]
	s.RUnlock()
	if !ok {
		missing(w, r)
		return
	}
	send(w, http.StatusOK, "application/json", user)
}

func (s *Store) list(w http.ResponseWriter, r *http.Request) {
	limit, err := strconv.Atoi(r.URL.Query().Get("limit"))
	if err != nil {
		limit = 20
	}
	users := []User{}
	s.RLock()
	for id := 1; id <= min(limit, 100); id++ {
		users = append(users, s.users[id])
	}
	s.RUnlock()
	send(w, http.StatusOK, "application/json", users)
}

func (s *Store) create(w http.ResponseWriter, r *http.Request) {
	var made NewUser
	if err := json.NewDecoder(r.Body).Decode(&made); err != nil {
		problem(w, http.StatusBadRequest, err.Error())
		return
	}
	s.Lock()
	user := User{count + 1 + s.posted, made.Name, made.Email, made.Age, made.Active}
	s.posted = (s.posted + 1) % slots
	s.users[user.ID] = user
	s.Unlock()
	send(w, http.StatusCreated, "application/json", user)
}

func main() {
	store := &Store{users: map[int]User{}}
	for id := 1; id <= count; id++ {
		store.users[id] = User{id, fmt.Sprintf("User %d", id), fmt.Sprintf("user%d@example.com", id), 20 + id%50, id%3 == 0}
	}
	http.HandleFunc("GET /users/{id}", store.find)
	http.HandleFunc("GET /users", store.list)
	http.HandleFunc("POST /users", store.create)
	http.HandleFunc("GET /health", func(w http.ResponseWriter, _ *http.Request) {
		w.Header().Set("Content-Type", "text/plain; charset=utf-8")
		w.Write([]byte("ok"))
	})
	http.HandleFunc("/", missing)
	log.Fatal(http.ListenAndServe("127.0.0.1:"+os.Args[1], nil))
}
