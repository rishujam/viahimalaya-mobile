import SwiftUI

/// About and data credits. The attribution is a licence obligation (OpenStreetMap
/// ODbL; the Copernicus wording is verbatim from its licence, Article 6(b) and (c)),
/// so it must stay reachable from Profile and must not be reworded.
struct AboutView: View {
    private var version: String {
        Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? ""
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                Text("Version \(version)").foregroundStyle(.secondary)
                Text("Free, offline-first navigation for Himalayan alpine trekking. Built for people walking these trails without a guide.")
                Text("Data sources").font(.title3.bold()).padding(.top, 8)
                Credit(title: "OpenStreetMap",
                       text: "Trail geometry and points of interest are © OpenStreetMap contributors, available under the Open Database License (ODbL 1.0).",
                       link: "openstreetmap.org/copyright",
                       url: "https://www.openstreetmap.org/copyright")
                Credit(title: "Copernicus WorldDEM-30",
                       text: "Elevation data: produced using Copernicus WorldDEM-30 © DLR e.V. 2010-2014 and © Airbus Defence and Space GmbH 2014-2018 provided under COPERNICUS by the European Union and ESA; all rights reserved.\n\nThe organisations in charge of the Copernicus programme by law or by delegation do not incur any liability for any use of the Copernicus WorldDEM-30.",
                       link: "spacedata.copernicus.eu",
                       url: "https://spacedata.copernicus.eu/collections/copernicus-digital-elevation-model")
                Credit(title: "Mapbox",
                       text: "Map rendering and offline tiles are provided by Mapbox.",
                       link: "mapbox.com/about/maps",
                       url: "https://www.mapbox.com/about/maps/")
            }
            .padding(16)
        }
        .navigationTitle("About")
    }
}

private struct Credit: View {
    let title: String
    let text: String
    let link: String
    let url: String

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(title).font(.headline)
            Text(text).font(.callout)
            if let target = URL(string: url) {
                Link(link, destination: target).font(.callout)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(16)
        .background(Color(.secondarySystemBackground), in: RoundedRectangle(cornerRadius: 16))
    }
}
