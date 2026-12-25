import SwiftUI
import Shared

struct ProfileView: View {
    @EnvironmentObject private var auth: AuthModel

    var body: some View {
        let user = auth.state.userProfile
        ScrollView {
            VStack(alignment: .leading, spacing: 24) {
                Text("Profile").font(.largeTitle.bold())

                VStack(spacing: 12) {
                    Image(systemName: "person.fill")
                        .font(.system(size: 36))
                        .frame(width: 80, height: 80)
                        .background(Color.accentColor.opacity(0.2), in: Circle())
                    Text(user?.name ?? "").font(.title2.bold())
                    HStack {
                        Stat(label: "Treks", value: "\(user?.treks ?? 0)")
                        Stat(label: "Distance", value: "\(user?.distance ?? 0) km")
                    }
                }
                .frame(maxWidth: .infinity)
                .padding(20)
                .background(Color(.secondarySystemBackground), in: RoundedRectangle(cornerRadius: 16))

                NavigationLink {
                    DownloadsView()
                } label: {
                    MenuRow(icon: "arrow.down.circle", title: "Downloaded Treks",
                            subtitle: "Your downloaded trails")
                }
                .buttonStyle(.plain)

                NavigationLink {
                    AboutView()
                } label: {
                    MenuRow(icon: "info.circle", title: "About & credits",
                            subtitle: "Version, data sources and licences")
                }
                .buttonStyle(.plain)

                Button(role: .destructive) {
                    auth.signOut()
                } label: {
                    Label("Sign Out", systemImage: "rectangle.portrait.and.arrow.right")
                        .frame(maxWidth: .infinity)
                }
                .buttonStyle(.bordered)
                .controlSize(.large)
            }
            .padding(16)
        }
        .toolbar(.hidden, for: .navigationBar)
    }
}

private struct Stat: View {
    let label: String
    let value: String
    var body: some View {
        VStack(spacing: 2) {
            Text(value).font(.headline)
            Text(label).font(.footnote).foregroundStyle(.secondary)
        }
        .frame(maxWidth: .infinity)
    }
}

private struct MenuRow: View {
    let icon: String
    let title: String
    let subtitle: String
    var body: some View {
        HStack(spacing: 14) {
            Image(systemName: icon).font(.title3).frame(width: 28)
            VStack(alignment: .leading, spacing: 2) {
                Text(title).font(.body.weight(.medium))
                Text(subtitle).font(.footnote).foregroundStyle(.secondary)
            }
            Spacer()
            Image(systemName: "chevron.right").foregroundStyle(.tertiary)
        }
        .padding(14)
        .background(Color(.secondarySystemBackground), in: RoundedRectangle(cornerRadius: 14))
        .contentShape(Rectangle())
    }
}
